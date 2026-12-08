#!/usr/bin/env python3
"""The engine behind the turn, subagent and push gates.

    gate.py run <edit|turn|subagent|commit|push> --root <repo> [--file <edited>] [--range <a>..<b>] [--force-modules "<m> ..."]
                                      [--dry-run] [--since <fingerprint>] [--classified -] [--deadline <epoch>]
    gate.py fingerprint --root <repo>
    gate.py scope --root <repo>          the turn's changed modules, and what they reach

`run` reads .prism/prism.yml, works out which files changed, plans the gate's
steps for them (runner.plan) and runs the plan under the repository's run lock.
The shell gates around it keep what is about the HARNESS: reading the event,
the block budget, the sign-off and the pass cache. What is about the
REPOSITORY -- which modules, which commands, what blocks -- is decided here,
once, for all three.

EXIT STATUS, which the shell gates act on:

  0   passed, or nothing to run. stdout holds a report when observed steps
      failed (posture: observe); the gate shows it without blocking.
  2   an enforced step failed. stderr holds the message for the agent.
  3   the gate cannot verify: prism.yml is missing or invalid, the base branch
      does not resolve, `modules.dependents` failed, the lock timed out. stderr
      says which. The gate must block: "cannot tell" is never "passed".
  4   nothing in this change is anything a step checks (no invocation planned);
      the turn gate signs off without running anything.

WHAT CHANGED, per gate:

  turn      the branch since it left the base branch, plus uncommitted and
            untracked work, so committing never shrinks the scope;
  subagent  uncommitted and untracked work only: what the subagent left;
  push      the range the push sends (--range, from the shell, which knows the
            ref being pushed), plus uncommitted and untracked work, which a
            commit chained before the push is about to send;
  commit    the files the commit will hold, predicted from the classifier's
            line on stdin (--classified -, lib/commit_predict.py), or every
            uncommitted change when it cannot be predicted (ADR 0038).

`--deadline` (commit and push) is the epoch time by which the hook must have
answered, computed by the dispatcher under the harness's own hook timeout. The
lock wait and every command stop there, and a gate cut off by it exits 3
whatever the posture: a harness that times a hook out lets the command through.

`fingerprint` prints `<tree id>-<prism.yml digest>`: git's own tree id for the
working tree as it stands (tracked and untracked, never ignored files),
computed in a scratch index so the real one is untouched. The turn gate's
sign-off and pass cache compare it exactly. With `run --since <sign-off>`, a
tree that moved only in files no step looks at (a Markdown edit, when no step
names Markdown) exits 4 without planning anything.
"""
import argparse
import hashlib
import io
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import config as config_lib  # noqa: E402
import contracts as contracts_lib  # noqa: E402
import modules as modules_lib  # noqa: E402
import commit_predict  # noqa: E402
import runner  # noqa: E402

OUTPUT_TAIL = 120
LOCK_WAIT = int(os.environ.get("PRISM_BUILD_LOCK_WAIT", "600"))

HEADLINE = {
    "edit": "EDIT CHECK FAILED",
    "turn": "VERIFICATION FAILED",
    "subagent": "SUBAGENT VERIFICATION FAILED",
    "commit": "COMMIT DENIED",
    "push": "PUSH DENIED",
}
NOT_VERIFIED = {"commit": "COMMIT NOT VERIFIED", "push": "PUSH NOT VERIFIED"}
AFTER = {
    "edit": "Fix it now, before you go on.",
    "turn": "Fix this before finishing.",
    "subagent": "Fix this before finishing.",
    "commit": "Fix this, then commit again.",
    "push": "Fix this, then push again.",
}


class CannotVerify(Exception):
    """The gate cannot reach a verdict; it must block, saying why."""


# --- git --------------------------------------------------------------------

def _git(root, *args, env=None):
    result = subprocess.run(["git", "-C", root] + list(args), stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE, env=env)
    return result.returncode, result.stdout.decode("utf-8", "replace"), result.stderr.decode("utf-8", "replace")


def _lines(text):
    return [line for line in text.splitlines() if line]


def base_branch(config):
    return os.environ.get("PRISM_BASE_BRANCH") or config.base_branch


def merge_base(root, branch):
    for ref in (branch, "origin/" + branch):
        status, out, _ = _git(root, "merge-base", ref, "HEAD")
        if status == 0 and out.strip():
            return out.strip()
    raise CannotVerify(
        "VERIFICATION BLOCKED — could not resolve the base branch.\n\n"
        "Tried %s and origin/%s; neither is an ancestor this repository can find.\n"
        "Set baseBranch in .prism/prism.yml to a branch that exists, or fetch it, then retry.\n"
        % (branch, branch))


def worktree_changes(root):
    status, tracked, error = _git(root, "diff", "--name-only", "HEAD")
    if status != 0:
        raise CannotVerify("VERIFICATION BLOCKED — git could not diff the working tree of %s:\n%s" % (root, error))
    status, untracked, error = _git(root, "ls-files", "--others", "--exclude-standard")
    if status != 0:
        raise CannotVerify("VERIFICATION BLOCKED — git could not list untracked files in %s:\n%s" % (root, error))
    return sorted(set(_lines(tracked)) | set(_lines(untracked)))


def changed_files(root, gate, config, push_range=None):
    if gate == "subagent":
        return worktree_changes(root)
    if gate == "push":
        status, out, error = _git(root, "diff", "--name-only", push_range)
        if status != 0:
            raise CannotVerify(
                "PUSH DENIED — could not compute the changed files for %s.\n\n"
                "The range is no longer valid: a stale upstream, or a base commit that is gone.\n"
                "Re-fetch, or fix baseBranch in .prism/prism.yml, then push again.\n%s" % (push_range, error))
        # The hook runs before the command line does, so `git commit -am x &&
        # git push` is gated before that commit exists: the work it is about to
        # commit is still uncommitted here, and counts.
        return sorted(set(_lines(out)) | set(worktree_changes(root)))
    base = merge_base(root, base_branch(config))
    status, out, error = _git(root, "diff", "--name-only", base, "HEAD")
    if status != 0:
        raise CannotVerify("VERIFICATION BLOCKED — git could not diff %s..HEAD:\n%s" % (base, error))
    return sorted(set(_lines(out)) | set(worktree_changes(root)))


def _config_digest(root):
    try:
        with open(os.path.join(root, config_lib.DEFAULT_PATH), "rb") as handle:
            return hashlib.sha256(handle.read()).hexdigest()[:16]
    except OSError:
        return "none"


def working_tree(root):
    """git's tree id for the working tree as it stands (tracked and untracked, not ignored).

    Written through a scratch copy of the index, so the real index is never
    touched. The tree object lands in the object store, where `--since` can
    diff against it later; git prunes it only after it has been unreferenced
    for weeks, and a pruned one just means "cannot tell", which verifies.
    """
    status, index, _ = _git(root, "rev-parse", "--git-path", "index")
    if status != 0:
        raise CannotVerify("prism: %s is not a git repository." % root)
    index = index.strip()
    if not os.path.isabs(index):
        index = os.path.join(root, index)
    scratch = tempfile.mkdtemp(prefix="prism-fp-")
    try:
        scratch_index = os.path.join(scratch, "index")
        if os.path.exists(index):
            shutil.copyfile(index, scratch_index)
        env = dict(os.environ, GIT_INDEX_FILE=scratch_index)
        status, _, error = _git(root, "add", "-A", "--", ".", env=env)
        if status != 0:
            raise CannotVerify("prism: git could not read the working tree: %s" % error.strip())
        status, tree, error = _git(root, "write-tree", env=env)
        if status != 0:
            raise CannotVerify("prism: git could not hash the working tree: %s" % error.strip())
    finally:
        shutil.rmtree(scratch, ignore_errors=True)
    return tree.strip()


def fingerprint(root):
    """`<tree id>-<prism.yml digest>`: the whole working tree's content, and the configuration."""
    return "%s-%s" % (working_tree(root), _config_digest(root))


def nothing_relevant_since(root, config, gate, since):
    """True when every file changed since the fingerprint `since` is one no step looks at.

    The turn gate's question after a sign-off is "did anything a step checks
    move since my last verdict". The branch diff cannot answer it: any real
    branch holds source changes from its first commit, so a turn spent
    editing Markdown would re-run every step over the whole branch. 0.8.1
    learned that the hard way and fingerprinted only gate-relevant files; this
    is the same question for any stack, asked of prism.yml's own `files`. A
    step with no `files` looks at every file, so it keeps meaning "any change".

    False whenever it cannot tell: a different prism.yml, an unreadable or
    pruned tree, or a malformed fingerprint.
    """
    try:
        old_tree, old_config = since.rsplit("-", 1)
    except ValueError:
        return False
    if old_config != _config_digest(root):
        return False
    status, out, _ = _git(root, "diff", "--name-only", old_tree, working_tree(root))
    if status != 0:
        return False
    moved = _lines(out)
    steps = config.gates["turn" if gate == "subagent" else gate]
    return not any(modules_lib.matches(path, step.files) for path in moved for step in steps)


# --- the run lock -------------------------------------------------------------
#
# Parallel sessions share a checkout, and two builds writing the same output
# directories corrupt each other (0.8.1 observed it: two Stop gates a second
# apart, one deleting the other's in-progress test results). mkdir is the
# atomic primitive; the holder's pid lets a lock left by a killed gate be
# broken instead of waited on.

def lock_path(root):
    status, out, _ = _git(root, "rev-parse", "--git-path", "prism-run.lock")
    path = out.strip() if status == 0 and out.strip() else os.path.join(".git", "prism-run.lock")
    return path if os.path.isabs(path) else os.path.join(root, path)


def _alive(pid):
    """Whether a process is running. It must not signal it.

    On Windows, os.kill(pid, 0) does not probe: Python passes any signal but
    Ctrl-C and Ctrl-Break to TerminateProcess, so it KILLS a live holder, and
    for a dead one raises a plain OSError, which read as alive and made every
    gate wait out LOCK_WAIT (M7: the Windows suite hung, and killed its own
    shell). Windows asks for the process's exit code instead.
    """
    if os.name == "nt":
        return _alive_windows(pid)
    try:
        os.kill(pid, 0)
    except ProcessLookupError:
        return False
    except (PermissionError, OSError):
        return True
    return True


def _alive_windows(pid):
    import ctypes
    kernel32 = ctypes.windll.kernel32
    query_limited_information, still_active, access_denied = 0x1000, 259, 5
    handle = kernel32.OpenProcess(query_limited_information, False, int(pid))
    if not handle:
        # No such process; or one we may not open, which exists.
        return ctypes.GetLastError() == access_denied
    try:
        code = ctypes.c_ulong()
        if not kernel32.GetExitCodeProcess(handle, ctypes.byref(code)):
            return True
        return code.value == still_active
    finally:
        kernel32.CloseHandle(handle)


def acquire(root, deadline=None, gate=None):
    path = lock_path(root)
    waited = 0
    while True:
        try:
            os.mkdir(path)
            with open(os.path.join(path, "pid"), "w") as handle:
                handle.write(str(os.getpid()))
            return path
        except FileExistsError:
            try:
                with open(os.path.join(path, "pid")) as handle:
                    holder = int(handle.read().strip() or "0")
            except (OSError, ValueError):
                holder = 0
            if holder and not _alive(holder):
                shutil.rmtree(path, ignore_errors=True)
                continue
            if deadline is not None and time.time() >= deadline:
                raise CannotVerify(out_of_time(gate, "waiting for the repository's run lock (%s)" % path))
            if waited >= LOCK_WAIT:
                raise CannotVerify(
                    "VERIFICATION BLOCKED — another PRISM run has held the repository's run lock for over %ss\n"
                    "(%s, most likely a parallel session). Nothing was run: concurrent builds corrupt each\n"
                    "other, so this one refused to start. Retry when the other run finishes, or delete the\n"
                    "lock directory if it is stale.\n" % (LOCK_WAIT, path))
            time.sleep(2)
            waited += 2


def release(path):
    # Read, close, then remove: Windows refuses to delete a file that is open,
    # and rmtree's ignore_errors hid it, so the lock was never released there
    # and every later gate waited out LOCK_WAIT (M7).
    try:
        with open(os.path.join(path, "pid")) as handle:
            holder = handle.read().strip()
    except OSError:
        return
    if holder == str(os.getpid()):
        shutil.rmtree(path, ignore_errors=True)


# --- messages -----------------------------------------------------------------

#: A terminal's colour and cursor codes. A tool that colours its output when
#: the harness's environment asks it to (ruff under Cursor, measured in M6)
#: would otherwise put raw escapes in the message the agent reads.
ANSI = re.compile(r"\x1b\[[0-9;?]*[ -/]*[@-~]|\x1b\][^\x07\x1b]*(?:\x07|\x1b\\)")


def out_of_time(gate, doing):
    """The message for a gate its deadline cut off: never a pass, never observed."""
    return ("%s — PRISM's time limit for this hook ran out while %s.\n\n"
            "The harness lets a command through when its hook runs out of time, so PRISM stops first\n"
            "and denies: nothing after this point was checked. Make the %s steps faster, or move slow\n"
            "ones to `gates.turn`, then try again.\n"
            % (NOT_VERIFIED.get(gate, HEADLINE.get(gate, "NOT VERIFIED")), doing, gate))


def _tail(text, lines=OUTPUT_TAIL):
    return "\n".join(ANSI.sub("", text).rstrip("\n").splitlines()[-lines:])


def failure_message(gate, inv, result, root=None):
    where = " in %s" % ", ".join(modules_lib.spoken(m.name) for m in inv.modules) if inv.modules else ""
    where = " for %s" % inv.file if inv.file else where
    reason = "ran past its time limit" if result.timed_out else "failed (exit %s)" % result.status
    message = ("%s — step \"%s\"%s %s.\n\n%s\n\n%s Re-run with:\n  %s\n"
               % (HEADLINE[gate], inv.step.name, where, reason, _tail(result.output), AFTER[gate], inv.command))
    # ADR 0031: a caveat is named when it can matter, which is when its step fails.
    known = contracts_lib.caveats(root, inv.step.gate, inv.step.name) if root else []
    if known:
        message += ("\nThis step's tool has known caveats (.prism/CONTRACTS.md); one may be the cause:\n%s\n"
                    % "\n".join("  - %s" % line for line in known))
    return message


def observed_report(gate, observed):
    lines = ["prism: %d step%s failed but observe only, so the %s gate did not block:"
             % (len(observed), "" if len(observed) == 1 else "s", gate)]
    for inv, result in observed:
        where = " (%s)" % ", ".join(modules_lib.spoken(m.name) for m in inv.modules) if inv.modules else ""
        lines.append("  %s%s: exit %s — %s" % (inv.step.name, where, result.status, inv.command))
    lines.append("Promote them with ./prism promote once they pass.")
    return "\n".join(lines)


# --- run --------------------------------------------------------------------------

# --- edit failures, carried to the turn ----------------------------------------
#
# On Claude Code the edit gate's exit 2 stops the agent at the file. On Cursor
# and Antigravity the after-edit event is observational: the check runs, the
# fix is applied, and the failure goes nowhere the agent reads (measured in the
# M3 matrix, 2026-10-19: Cursor 2026.10.16 showed the agent nothing, twice).
# So every edit failure is remembered here, and the turn gate re-checks exactly
# those files before anything else. A file that now passes, or no longer
# exists, is forgotten; one that still fails sends the turn back, whatever the
# posture says, because the edit gate ignores posture too.

EDIT_FAILED = "edit-failed"


def _state_dir(root):
    return os.environ.get("PRISM_STATE_DIR") or os.path.join(root, ".prism", "verify", "state")


def edit_failures(root):
    try:
        with open(os.path.join(_state_dir(root), EDIT_FAILED), encoding="utf-8") as handle:
            return sorted({line.strip() for line in handle if line.strip()})
    except OSError:
        return []


def _write_edit_failures(root, files):
    directory = _state_dir(root)
    path = os.path.join(directory, EDIT_FAILED)
    try:
        if not files:
            if os.path.exists(path):
                os.remove(path)
            return
        os.makedirs(directory, exist_ok=True)
        tmp = path + ".tmp"
        with open(tmp, "w", encoding="utf-8", newline="\n") as handle:
            handle.write("".join("%s\n" % f for f in sorted(set(files))))
        os.replace(tmp, path)
    except OSError:
        pass  # memory, not a verdict: losing it costs a re-check, never a pass


def remember_edit(root, edited, failed):
    files = set(edit_failures(root))
    if failed:
        files.add(edited)
    else:
        files.discard(edited)
    _write_edit_failures(root, files)


def recheck_edits(root, gate):
    """(status, message) for the remembered edit failures, re-run now."""
    still = []
    messages = []
    for edited in edit_failures(root):
        if not os.path.isfile(os.path.join(root, edited)):
            continue
        status, _out, err = run("edit", root, edited=edited)
        if status == 2:
            still.append(edited)
            messages.append(err.rstrip())
    _write_edit_failures(root, still)
    if not still:
        return 0, ""
    head = ("%s — the edit check still fails on %s. It failed when the file was written, and "
            "nothing since has fixed it.\n\n" % (HEADLINE[gate], ", ".join(still)))
    return 2, head + "\n\n".join(messages) + "\n\n" + AFTER[gate] + "\n"


def pass_line(outcome):
    """`PASS — <step> (<modules>), ...` for a gate that passed: what a person typing
    `./prism run` reads, so a pass is not mistaken for nothing having run (M8).
    The hooks never ask for it; an agent's passing turn stays silent."""
    order, scope = [], {}
    observed = [inv for inv, _result in outcome.observed]
    failed = []
    for inv, _result in outcome.results:
        name = inv.step.name
        if inv in observed:
            # It failed and only observes: never reported as a pass.
            if name not in failed:
                failed.append(name)
            continue
        if name not in scope:
            order.append(name)
            scope[name] = []
        for item in [m.name for m in inv.modules] or ([inv.file] if inv.file else []):
            if item not in scope[name]:
                scope[name].append(item)
    parts = ["%s (%s)" % (n, ", ".join(scope[n])) if scope[n] else n for n in order]
    if not parts:
        return ""
    return "PASS — " + ", ".join(parts) + ("; observed, not passed: %s" % ", ".join(failed) if failed else "")


def run(gate, root, push_range=None, forced=None, dry_run=False, since=None, edited=None, summary=False,
        classified=None, deadline=None):
    """(exit status, stdout text, stderr text) for one gate run.

    `since` is the turn gate's last sign-off fingerprint: when nothing a step
    looks at has moved since then, the run ends at once with 4.

    `edited` is the edit gate's file, relative to the root. That gate runs
    the `gates.edit` steps for that one file: every step enforces (posture and
    baselines are for findings that already existed; this file was just
    written), nothing widens, and no run lock is taken, because an edit must
    never wait behind a turn gate's build.
    """
    try:
        config = config_lib.load(root=root)
    except config_lib.ConfigError as error:
        raise CannotVerify("%s — PRISM cannot read its configuration:\n\n%s\n\nFix .prism/prism.yml, then retry.\n"
                           % (HEADLINE[gate], "\n".join(error.errors)))
    if gate == "commit" and not config.gates["commit"]:
        # No commit steps: the commit gate does nothing at all, refusals
        # included, so a 1.0 install behaves exactly as before (ADR 0038).
        # A person asking (./prism run commit) is told why nothing ran.
        if summary:
            return 0, "prism: .prism/prism.yml has no commit steps (gates.commit), so a commit runs nothing.", ""
        return 4, "", ""
    prediction = None
    if gate == "commit":
        prediction, early = _commit_prediction(root, classified)
        if early is not None:
            return early
    try:
        found = modules_lib.discover(root, config)
    except modules_lib.ModuleError as error:
        raise CannotVerify("%s — %s\n" % (HEADLINE[gate], error))
    if gate == "turn" and not dry_run:
        recheck_status, recheck_message = recheck_edits(root, gate)
        if recheck_status:
            return recheck_status, "", recheck_message
    if since and forced is None and not dry_run and nothing_relevant_since(root, config, gate, since):
        return 4, "", ""
    forced_modules = None
    if gate == "edit":
        changed = [edited] if edited else []
    elif forced is not None:
        forced_modules = []
        for name in forced.split():
            module = found.named(name)
            if module is None:
                raise CannotVerify("%s — the forced module %s is not a module here.\n" % (HEADLINE[gate], name))
            forced_modules.append(module)
        changed = []
    elif gate == "commit":
        changed = prediction["files"]
    else:
        changed = changed_files(root, gate, config, push_range)
    if gate != "edit" and forced is not None:
        changed = []

    widen = None
    if config.dependents and gate in ("turn", "push"):
        def widen(chosen):
            return modules_lib.with_dependents(found, chosen, config.dependents, root, runner.run_shell)
    try:
        the_plan = runner.plan(config, gate if gate != "subagent" else "turn", changed, found, widen,
                               forced=forced_modules, per_module_only=gate == "subagent",
                               widen=gate not in ("subagent", "edit"), ignore_posture=gate == "edit")
    except modules_lib.ModuleError as error:
        raise CannotVerify("%s — %s\n" % (HEADLINE[gate], error))

    covered = coverage_modules(config, found, changed, forced_modules) if gate == "push" else []
    exempt = exempt_modules(config, found, changed, forced_modules) if gate == "push" else []
    # Contract V3: a module the push changes but coverage skips is named, so a
    # skipped check cannot be mistaken for one that passed.
    named = "\n".join("prism: coverage not checked for %s: floor 0, exempt (contract V3). Measure it with "
                      "./prism coverage %s, then ./prism coverage --raise %s." % (m.name, m.name, m.name)
                      for m in exempt)
    if dry_run:
        lines = ["would run: %s%s" % (inv.command, "  (observe)" if inv.posture == "observe" else "")
                 for inv in the_plan.invocations]
        lines += ["would check coverage: %s" % m.name for m in covered]
        lines += ["would not check coverage: %s (floor 0)" % m.name for m in exempt]
        return 0, "", "\n".join(lines) + ("\n" if lines else "")
    if gate == "commit":
        notes = []
        if prediction["unpredictable"]:
            notes.append("prism: this commit could not be predicted (%s), so every uncommitted change was "
                         "checked." % prediction["unpredictable"])
        left_out = commit_predict.left_out_in(found, prediction)
        if left_out:
            notes.append("prism: in the same module but not in this commit: %s" % ", ".join(left_out))
        named = "\n".join(notes)
    if not the_plan.invocations and not covered:
        return (0, named, "") if named else (4, "", "")
    if not the_plan.invocations:
        return coverage_check(root, config, covered, named)

    timeout = runner.DEFAULT_TIMEOUTS[{"push": "push", "edit": "edit", "commit": "commit"}.get(gate, "turn")]
    if gate == "edit":
        outcome = runner.execute(the_plan, root, timeout=timeout)
    else:
        held = acquire(root, deadline, gate)
        try:
            outcome = runner.execute(the_plan, root, timeout=timeout, deadline=deadline)
        finally:
            release(held)
    if outcome.expired:
        inv, _result = outcome.expired
        raise CannotVerify(out_of_time(gate, "`%s` was %s" % (
            inv.step.name, "running" if _result is not None else "about to start")))
    report = observed_report(gate, outcome.observed) if outcome.observed else ""
    if named:
        report = (report + "\n" if report else "") + named
    if summary and not outcome.failed:
        line = pass_line(outcome)
        report = (report + "\n" if report else "") + line if line else report
    if outcome.failed:
        inv, result = outcome.failed
        message = failure_message(gate, inv, result, root)
        if outcome.not_run:
            message += "\nNot run, because this failed first: %s\n" % ", ".join(
                sorted({i.step.name for i in outcome.not_run}))
        if report:
            message += "\n" + report + "\n"
        return 2, "", message
    if covered:
        if deadline is not None and time.time() >= deadline:
            raise CannotVerify(out_of_time(gate, "the steps passed and coverage was still to be checked"))
        return coverage_check(root, config, covered, report)
    return 0, report, ""


def _commit_prediction(root, classified):
    """(prediction, None), or (None, a finished (status, out, err)) for the commit gate.

    `classified` is the rest of the classifier's `commit ...` line: `verify
    <json>`, `skip <reason>` or `refuse <reason>`. A refusal is decided here,
    after gates.commit was found to have steps, so a repository without commit
    steps never sees one.
    """
    verdict, _, rest = (classified or "").strip().partition(" ")
    if verdict == "skip":
        return None, (4, "", "")
    if verdict == "refuse":
        return None, (2, "", "COMMIT DENIED — run git commit as its own command.\n\n%s\n" % rest)
    if verdict != "verify":
        raise CannotVerify("COMMIT DENIED — gate.py was not given the classified commit (got %r).\n" % classified)
    try:
        import json
        chain = json.loads(rest)
    except ValueError as error:
        raise CannotVerify("COMMIT DENIED — the classified commit is not JSON: %s\n" % error)
    try:
        prediction = commit_predict.predict(root, chain)
    except commit_predict.Unpredictable as why:
        raise CannotVerify("COMMIT DENIED — PRISM could not read the repository's state: %s\n" % why)
    if prediction["refuse"]:
        return None, (2, "", commit_predict.refusal_message(prediction["refuse"]))
    return prediction, None


# --- coverage at push ---------------------------------------------------------
#
# After every push step has passed, and only when prism.yml has floors. The
# gate CHECKS a recorded measurement (lib/coverage.py) and never produces one:
# producing coverage inside a hook is an hour a timeout turns into an
# unverified push.

def coverage_modules(config, found, changed, forced_modules):
    """The modules whose coverage the push answers for: the ones it changes.

    Owners of the push range's changed files, any file at all (coverage has no
    `files`), widened to every module by a file in no submodule, as the steps
    are. Never widened by `modules.dependents`: a dependent's code did not
    change, so neither did its measurement.
    """
    import coverage as coverage_lib
    if not coverage_lib.has_floors(config):
        return []
    if forced_modules is not None:
        chosen = forced_modules
    else:
        chosen, _ = found.select(changed)
    return [m for m in chosen if coverage_lib.checked(config, m)]


def exempt_modules(config, found, changed, forced_modules):
    """The modules the push changes whose coverage is not checked: a floor of 0."""
    import coverage as coverage_lib
    if not coverage_lib.has_floors(config):
        return []
    chosen = forced_modules if forced_modules is not None else found.select(changed)[0]
    return [m for m in chosen if coverage_lib.floor_for(config, m) == 0]


COVERAGE_WHY = {
    "low": "Write tests until it reaches its floor, then measure it again.",
    "no-report": "There is no coverage report for it.",
    "no-record": "Its report was never recorded, so PRISM cannot tell which code it measured.",
    "stale": "The module or its report changed since the coverage was recorded.",
    "no-line-data": "Its report has no lines in it.",
    "unreadable": "Its report is not JaCoCo, Cobertura or lcov that PRISM can read.",
}


# The verdicts the push gate measures itself, when the repository says how.
MEASURE_AT_PUSH = ("no-report", "no-record", "stale")


def coverage_check(root, config, covered, report):
    """(status, stdout, stderr) for the coverage floors of `covered`, after the steps passed."""
    import coverage as coverage_lib
    try:
        tree_id = coverage_lib.tree(root)
        verdicts = [coverage_lib.verdict(root, config, m, tree_id) for m in covered]
    except coverage_lib.CoverageError as error:
        raise CannotVerify("PUSH DENIED — PRISM could not check coverage: %s\n" % error)
    # A record that is missing or no longer matches the code is measured here,
    # with the repository's own `coverage.produce`, rather than denied with
    # "run ./prism coverage": the agent would only run that and push again. The
    # record is still only what that command just measured on this tree.
    unmeasured = [v.module for v in verdicts if v.word in MEASURE_AT_PUSH]
    if unmeasured and config.coverage_produce:
        progress = io.StringIO()
        try:
            coverage_lib.produce(root, config, unmeasured, out=progress)
            tree_id = coverage_lib.tree(root)
            verdicts = [coverage_lib.verdict(root, config, m, tree_id) for m in covered]
        except coverage_lib.CoverageError as error:
            return 2, "", "PUSH DENIED — PRISM could not measure coverage for %s.\n%s\n" % (
                ", ".join(modules_lib.spoken(m.name) for m in unmeasured), error)
        line = "prism: measured coverage for %s" % ", ".join(m.name for m in unmeasured)
        report = (report + "\n" if report else "") + line
    denied = [v for v in verdicts if not v.ok]
    observed = [v for v in verdicts if v.observed and not v.detail.startswith("pass")]
    if observed:
        lines = ["prism: coverage observes %s, so the push gate did not block:"
                 % ", ".join(modules_lib.spoken(v.module.name) for v in observed)]
        lines += ["  %s: %s" % (modules_lib.spoken(v.module.name), v.detail) for v in observed]
        report = (report + "\n" if report else "") + "\n".join(lines)
    if not denied:
        return 0, report, ""
    blocks = []
    for v in denied:
        blocks.append("PUSH DENIED — coverage for %s: %s\n%s\nRun: ./prism coverage %s\n"
                      % (modules_lib.spoken(v.module.name), v.line(), COVERAGE_WHY.get(v.word, ""), v.module.name))
    message = "\n".join(blocks)
    if report:
        message += "\n" + report + "\n"
    return 2, "", message


def scope(root):
    """(changed modules, modules the change reaches) for the turn's change, by name."""
    try:
        config = config_lib.load(root=root)
        found = modules_lib.discover(root, config)
    except (config_lib.ConfigError, modules_lib.ModuleError) as error:
        raise CannotVerify("%s\n" % error)
    chosen, _ = found.select(changed_files(root, "turn", config))
    reached = chosen
    if config.dependents and chosen:
        try:
            reached = modules_lib.with_dependents(found, chosen, config.dependents, root, runner.run_shell)
        except modules_lib.ModuleError as error:
            raise CannotVerify("%s\n" % error)
    return [m.name for m in chosen], [m.name for m in reached]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = parser.add_subparsers(dest="cmd", required=True)
    cmd = sub.add_parser("run")
    cmd.add_argument("gate", choices=("edit", "turn", "subagent", "commit", "push"))
    cmd.add_argument("--file", help="the edited file (edit gate), relative to --root or absolute")
    cmd.add_argument("--root", required=True)
    cmd.add_argument("--range")
    cmd.add_argument("--force-modules")
    cmd.add_argument("--dry-run", action="store_true")
    cmd.add_argument("--since", help="the last sign-off fingerprint (turn gate)")
    cmd.add_argument("--summary", action="store_true", help="on a pass, say which steps ran (./prism run)")
    cmd.add_argument("--classified", help="commit gate: '-' to read the classifier's commit line from stdin")
    cmd.add_argument("--deadline", type=float, help="commit and push: the epoch time the hook must answer by")
    fp = sub.add_parser("fingerprint")
    fp.add_argument("--root", required=True)
    sc = sub.add_parser("scope")
    sc.add_argument("--root", required=True)
    args = parser.parse_args(argv)
    root = os.path.abspath(args.root)
    try:
        if args.cmd == "fingerprint":
            print(fingerprint(root))
            return 0
        if args.cmd == "scope":
            changed, reached = scope(root)
            print("MODULES %s" % " ".join(changed))
            print("SCOPE %s" % " ".join(reached))
            return 0
        classified = None
        if args.gate == "commit":
            if args.classified != "-":
                raise CannotVerify("COMMIT DENIED — gate.py was not given the classified commit (--classified -).\n")
            classified = sys.stdin.read()
        if args.deadline is not None and args.gate not in ("commit", "push"):
            raise CannotVerify("%s — --deadline is for the commit and push gates.\n" % HEADLINE[args.gate])
        if args.gate == "push" and not args.range and args.force_modules is None:
            raise CannotVerify("PUSH DENIED — gate.py was not given the range the push sends.\n")
        edited = None
        if args.gate == "edit":
            if not args.file:
                raise CannotVerify("EDIT CHECK FAILED — gate.py was not given the edited file.\n")
            # Real paths on both sides: a harness may name the file through a
            # symlink (macOS /tmp is /private/tmp) while git names the root by
            # its real path, and the plain relpath then walked out of the
            # repository and skipped the file without a word (M3 matrix).
            edited = os.path.relpath(os.path.realpath(os.path.join(root, args.file)),
                                     os.path.realpath(root)).replace(os.sep, "/")
            if edited.startswith("../"):
                return 4  # a file outside this repository is not this gate's
        status, out, err = run(args.gate, root, args.range, args.force_modules, args.dry_run, args.since,
                               edited, summary=args.summary, classified=classified, deadline=args.deadline)
        if args.gate == "edit" and edited is not None and not args.dry_run:
            remember_edit(root, edited, status == 2)
    except CannotVerify as error:
        sys.stderr.write(str(error))
        return 3
    if out:
        sys.stdout.write(out if out.endswith("\n") else out + "\n")
    if err:
        sys.stderr.write(err)
    return status


if __name__ == "__main__":
    sys.exit(main())
