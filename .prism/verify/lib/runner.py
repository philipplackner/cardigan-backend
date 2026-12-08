#!/usr/bin/env python3
"""Turn a gate's steps into commands, and run them: placeholders, sh, timeouts, fail-fast.

    runner.py plan <gate> [--root <repo>] [--file <prism.yml>] [--dependents] < changed-paths
    runner.py run  <gate> [--root <repo>] [--file <prism.yml>] [--dependents] [--timeout <s>] < changed-paths

PLAN, THEN RUN. `plan()` decides every command a gate would run for a set of
changed files and runs nothing; `execute()` runs a plan. The split is what makes
the golden test and the dry run possible without a build, and it means a dry
run reports exactly what a real run would do.

HOW OFTEN A STEP RUNS follows from its placeholders (config.step_mode):

    {file}                 once per changed file that matches `files` (edit only)
    {module} / {path}      once per module in scope
    {modules}              once, with every module in scope
    {modules:<task>}       once, as `:a:<task> :b:<task>`
    (none)                 once, for the repository, when any matching file changed

Every value is shell-quoted before it is put into the command, so a file called
`a b;rm -rf x.kt` is one argument and nothing more.

THE SAME SHELL ON EVERY OS. Commands run as `sh -c <command>` from the
repository root; on Windows that is Git Bash's sh, which `PRISM_SH` names.
Commands written for one OS's shell are thereby the same commands on the other.

FAIL-FAST. Steps run in order and the first failure stops the gate; what did
not run is reported as not run, never as passed. A command that outlives its
timeout is killed with everything it started and counts as a failure.
"""
import argparse
import os
import shlex
import signal
import subprocess
import sys
import time

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import config as config_lib  # noqa: E402

# Seconds a single command may run. The edit gate interrupts the agent on every
# file it writes, so it gets a short budget; turn and push run builds.
DEFAULT_TIMEOUTS = {"edit": 60, "turn": 1800, "commit": 600, "push": 3600}


def expand(command, file=None, module=None, modules=None):
    """`command` with its placeholders replaced by shell-quoted values."""
    def replace(match):
        name, task = match.group(1), match.group(2)
        if name == "file":
            return shlex.quote(file)
        if name == "module":
            return shlex.quote(module.name)
        if name == "path":
            return shlex.quote(module.path)
        if name == "modules":
            if task is None:
                return " ".join(shlex.quote(m.name) for m in modules)
            return " ".join(shlex.quote(m.task(task)) for m in modules)
        return match.group(0)
    return config_lib.PLACEHOLDER.sub(replace, command)


class Invocation:
    """One command a step will run, why, and whether its failure blocks."""

    def __init__(self, step, command, fix=None, file=None, modules=None, posture="enforce"):
        self.step = step
        self.command = command
        self.fix = fix
        self.file = file
        self.modules = modules or []
        self.posture = posture

    def to_dict(self):
        out = {"step": self.step.name, "command": self.command, "posture": self.posture}
        if self.fix:
            out["fix"] = self.fix
        if self.file:
            out["file"] = self.file
        if self.modules:
            out["modules"] = [m.name for m in self.modules]
        return out


class Skip:
    """A step that will not run, and the reason, so `status` can say it."""

    def __init__(self, step, reason):
        self.step = step
        self.reason = reason


class Plan:
    def __init__(self, gate):
        self.gate = gate
        self.invocations = []
        self.skipped = []
        self.widened = False

    def commands(self):
        return [inv.command for inv in self.invocations]


def plan(config, gate, changed, found, dependents=None, steps_gate=None, forced=None,
         per_module_only=False, widen=True, ignore_posture=False):
    """Every command `gate` runs for the `changed` files.

    `found` is modules.discover(); `dependents(modules) -> modules` widens a
    per-module step's scope (modules.with_dependents, bound by the caller), and
    is not applied at the edit gate, which answers for one file in seconds.

    The subagent gate uses the rest: `steps_gate="turn"` (it runs the turn's
    steps), `per_module_only` (a repo-wide step would block one subagent over
    another's work; unless the repository has no submodules, when it is the
    one module and every step is its own), and `widen=False` (a file in no submodule is the turn
    gate's business, not this subagent's). `forced` names the modules outright,
    for the test seams; every step then runs.

    POSTURE splits a per-module step: the modules that enforce run in one
    invocation and the ones that observe in another, so an observed module's
    failure is reported without blocking and an enforced one's still blocks.
    `ignore_posture` makes every step enforce: the edit gate's, which answers
    for the file just written and has nothing to baseline.
    """
    result = Plan(gate)
    changed = [p for p in (changed or []) if p]
    widened_scopes = {}  # one dependents run per distinct scope, not per step
    for step in config.gates[steps_gate or gate]:
        # With no submodules the repository IS the one module, so its
        # repository-wide steps are that module's steps and still run.
        if per_module_only and found.has_submodules and step.mode not in ("module", "modules"):
            result.skipped.append(Skip(step, "runs for the whole repository, which a subagent does not answer for"))
            continue
        if forced is not None:
            hits = list(changed)
        else:
            hits = [p for p in changed if _matches(p, step.files)]
            if not hits:
                result.skipped.append(Skip(step, "no changed file matches %s" % (", ".join(step.files) if step.files else "any file")))
                continue
        posture = "enforce" if ignore_posture else config.posture_for(step.name)
        if step.mode == "file":
            for path in hits:
                fix = expand(step.fix, file=path) if step.fix else None
                result.invocations.append(Invocation(step, expand(step.run, file=path), fix=fix, file=path, posture=posture))
            continue
        if step.mode == "repo":
            fix = expand(step.fix) if step.fix else None
            result.invocations.append(Invocation(step, step.run, fix=fix, posture=posture))
            continue
        if forced is not None:
            chosen, widened = list(forced), False
        else:
            chosen, widened = found.select(hits, step.files, widen=widen)
        result.widened = result.widened or widened
        if dependents is not None and gate != "edit" and chosen:
            key = tuple(m.name for m in chosen)
            if key not in widened_scopes:
                widened_scopes[key] = dependents(chosen)
            chosen = widened_scopes[key]
        if not chosen:
            result.skipped.append(Skip(step, "no changed file is inside a module"))
            continue
        groups = {}
        for module in chosen:
            groups.setdefault("enforce" if ignore_posture else config.posture_for(step.name, module.name),
                              []).append(module)
        for group_posture in ("enforce", "observe"):
            members = groups.get(group_posture)
            if not members:
                continue
            if step.mode == "modules":
                fix = expand(step.fix, modules=members) if step.fix else None
                result.invocations.append(Invocation(step, expand(step.run, modules=members), fix=fix,
                                                     modules=members, posture=group_posture))
            else:
                for module in members:
                    fix = expand(step.fix, module=module) if step.fix else None
                    result.invocations.append(Invocation(step, expand(step.run, module=module), fix=fix,
                                                         modules=[module], posture=group_posture))
    return result


def _matches(path, patterns):
    import modules as modules_lib
    return modules_lib.matches(path, patterns)


# --- running ----------------------------------------------------------------

class Result:
    def __init__(self, command, status, output, seconds, timed_out=False):
        self.command = command
        self.status = status
        self.output = output
        self.seconds = seconds
        self.timed_out = timed_out


def shell():
    return os.environ.get("PRISM_SH") or "sh"


#: Seconds to keep reading a timed-out command's output after it is killed.
KILL_GRACE = 5


def run_shell(command, root, timeout=None, env=None):
    """Run `command` with sh from `root`; stdout and stderr together, in order."""
    started = time.monotonic()
    options = {}
    if os.name == "nt":
        options["creationflags"] = getattr(subprocess, "CREATE_NEW_PROCESS_GROUP", 0)
    else:
        options["start_new_session"] = True
    try:
        process = subprocess.Popen([shell(), "-c", command], cwd=root, env=env,
                                   stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                                   stderr=subprocess.STDOUT, **options)
    except OSError as error:
        return Result(command, 127, "prism: cannot start %s: %s\n" % (shell(), error), 0.0)
    try:
        output, _ = process.communicate(timeout=timeout)
        timed_out = False
    except subprocess.TimeoutExpired:
        _kill_tree(process)
        try:
            output, _ = process.communicate(timeout=KILL_GRACE)
        except subprocess.TimeoutExpired:
            # Something the kill did not reach still holds the output pipe: on
            # Windows, taskkill /T misses processes Git Bash started, and
            # waiting for the pipe waited for them (30 s for a 1 s limit, M7).
            # The command itself is gone; stop reading.
            process.kill()
            output = b""
        timed_out = True
    text = output.decode("utf-8", "replace")
    seconds = time.monotonic() - started
    if timed_out:
        text += "\nprism: stopped after %ds: the command ran past its time limit.\n" % timeout
        return Result(command, 124, text, seconds, timed_out=True)
    return Result(command, process.returncode, text, seconds)


def _kill_tree(process):
    """Stop the command and everything it started (a Gradle client, a test JVM)."""
    if os.name == "nt":
        subprocess.run(["taskkill", "/F", "/T", "/PID", str(process.pid)],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False)
        return
    try:
        os.killpg(process.pid, signal.SIGKILL)
    except OSError:
        process.kill()


class Outcome:
    """What a gate run did: each command's result, and the failure that stopped it."""

    def __init__(self, gate):
        self.gate = gate
        self.results = []  # (Invocation, Result)
        self.failed = None  # (Invocation, Result) of the enforced failure that stopped the gate
        self.observed = []  # (Invocation, Result) of failures that observe, and so did not block
        self.not_run = []  # Invocations after the failure
        # (Invocation, Result or None) when the caller's deadline ran out: the
        # command killed by it, or the one that never started. Not a failure
        # and not observed: nothing after this point was checked (ADR 0038).
        self.expired = None

    @property
    def passed(self):
        return self.failed is None


def _bounded(timeout, deadline):
    """(seconds, whether the deadline is what bounds them) for the next command."""
    if deadline is None:
        return timeout, False
    remaining = deadline - time.time()
    if timeout is None or remaining < timeout:
        return max(remaining, 0.0), True
    return timeout, False


def execute(the_plan, root, timeout=None, env=None, deadline=None):
    """Run a plan in order, stopping at the first failure.

    `deadline` is an epoch time from the hook's dispatcher: no command may run
    past it, because a harness that times its hook out lets the command through
    (Codex, measured 2026-12-01). A command cut off by it sets `expired`.
    """
    if timeout is None:
        timeout = DEFAULT_TIMEOUTS.get(the_plan.gate)
    outcome = Outcome(the_plan.gate)
    base_env = dict(os.environ if env is None else env)
    base_env["PRISM_ROOT"] = root
    base_env["PRISM_GATE"] = the_plan.gate
    for index, inv in enumerate(the_plan.invocations):
        step_env = dict(base_env, PRISM_STEP=inv.step.name)
        limit, bound = _bounded(timeout, deadline)
        if limit <= 0:
            outcome.expired = (inv, None)
            outcome.not_run = the_plan.invocations[index:]
            return outcome
        if inv.fix:
            # A fix's own exit status is not the verdict: `ktlint --format`
            # exits non-zero when something is left that it cannot repair, and
            # `run` is what says so. Only a fix that hangs is a failure.
            fixed = run_shell(inv.fix, root, timeout=limit, env=step_env)
            if fixed.timed_out and bound:
                outcome.results.append((inv, fixed))
                outcome.expired = (inv, fixed)
                outcome.not_run = the_plan.invocations[index + 1:]
                return outcome
            if fixed.timed_out and inv.posture == "observe":
                outcome.results.append((inv, fixed))
                outcome.observed.append((inv, fixed))
                continue
            if fixed.timed_out:
                outcome.results.append((inv, fixed))
                outcome.failed = (inv, fixed)
                outcome.not_run = the_plan.invocations[index + 1:]
                return outcome
        limit, bound = _bounded(timeout, deadline)
        if limit <= 0:
            outcome.expired = (inv, None)
            outcome.not_run = the_plan.invocations[index:]
            return outcome
        result = run_shell(inv.command, root, timeout=limit, env=step_env)
        outcome.results.append((inv, result))
        if result.timed_out and bound:
            outcome.expired = (inv, result)
            outcome.not_run = the_plan.invocations[index + 1:]
            return outcome
        if result.status != 0 and inv.posture == "observe":
            # Reported, never blocking: posture says these findings are known.
            outcome.observed.append((inv, result))
            continue
        if result.status != 0:
            outcome.failed = (inv, result)
            outcome.not_run = the_plan.invocations[index + 1:]
            return outcome
    return outcome


def main(argv=None):
    import json
    import modules as modules_lib
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = parser.add_subparsers(dest="cmd", required=True)
    for name in ("plan", "run"):
        cmd = sub.add_parser(name)
        cmd.add_argument("gate", choices=config_lib.GATES)
        cmd.add_argument("--root", default=os.getcwd())
        cmd.add_argument("--file")
        cmd.add_argument("--dependents", action="store_true",
                         help="widen per-module steps with modules.dependents")
        if name == "run":
            cmd.add_argument("--timeout", type=float)
    args = parser.parse_args(argv)
    root = os.path.abspath(args.root)
    try:
        config = config_lib.load(args.file, None if args.file else root)
        found = modules_lib.discover(root, config)
    except (config_lib.ConfigError, modules_lib.ModuleError) as error:
        sys.stderr.write("%s\n" % error)
        return 1
    changed = [line.strip() for line in sys.stdin if line.strip()]
    widen = None
    if args.dependents and config.dependents:
        def widen(chosen):
            return modules_lib.with_dependents(found, chosen, config.dependents, root, run_shell)
    try:
        the_plan = plan(config, args.gate, changed, found, widen)
    except modules_lib.ModuleError as error:
        sys.stderr.write("%s\n" % error)
        return 1
    if args.cmd == "plan":
        print(json.dumps({"gate": args.gate, "widened": the_plan.widened,
                          "invocations": [inv.to_dict() for inv in the_plan.invocations],
                          "skipped": [{"step": s.step.name, "reason": s.reason} for s in the_plan.skipped]},
                         indent=2))
        return 0
    outcome = execute(the_plan, root, timeout=args.timeout)
    for inv, result in outcome.results:
        mark = "ok  " if result.status == 0 else "FAIL"
        print("%s %s  (%.1fs)  %s" % (mark, inv.step.name, result.seconds, inv.command))
    if outcome.failed:
        inv, result = outcome.failed
        sys.stdout.write("\n%s failed (exit %s):\n%s" % (inv.step.name, result.status, result.output))
        for skipped in outcome.not_run:
            print("not run: %s  %s" % (skipped.step.name, skipped.command))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
