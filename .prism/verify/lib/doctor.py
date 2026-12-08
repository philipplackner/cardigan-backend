#!/usr/bin/env python3
"""Decide whether a repository can host PRISM, and whether an install works.

    doctor.py --preflight [--harness <name>] [--root <repo>]   before anything is written
    doctor.py [--harness <name>] [--root <repo>]               after the install: does it work?
    doctor.py --detect                                          which agent CLIs this machine has

`prism-doctor` (beside lib/) is the shell entry point; it resolves the root and
the interpreter and runs this.

THE VERDICT IS NOT THE INSTALLER'S TO GIVE. An agent that just spent fifteen
minutes wiring a repository is the least reliable judge of whether it wired it
correctly. The agent performs; this decides, and it PERFORMS nothing that
stays: a proof's planted file is removed whatever happens.

THE FAILURE IT EXISTS FOR is a false green: a step that runs, checks nothing,
and exits 0. 0.8.1 caught one shape of it (detekt loading zero rules) with a
Kotlin canary. 1.0 knows no tool, so a repository states its own canary: a
step's `proof` is a bad snippet and the text the step must print for it. D5
plants it, runs the step exactly as its gate would, and requires the finding.
A step with no proof is reported as not proven live, never as proven.

EVERY LINE IS ONE OF FOUR:

    PASS   checked, and fine
    FAIL   checked, and broken; exit 1
    ????   could not be decided; exit 2. An inability to ask the question is
           not an answer of no, so UNDETERMINED is never a pass.
    WARN   works, and costs something worth knowing (a slow edit step, comments
           lost on CLI edits). Never changes the exit status.

The last line is the verdict: `PASS — N checks.` (exit 0), `UNDETERMINED — ...`
(exit 2) or `FAIL — ...` (exit 1).

THE CHECKS. Preflight: P0 Python, P1 git, P2 prism.yml valid, P3 every command
resolves, P5 the named harness. Postflight: P2 and P3 again, D7 baseBranch, D8
the harness registration (probed, not read), D17 protected files, D10 posture, D13 modules, D11
baselines, D5 proofs, D14 edit latency, D16 YAML editing. Retired with 0.8.1's
Kotlin wiring: the old P1-P3 (Gradle, detekt, Kotlin floors), D1-D4, the D5
canary, D9 (version catalog) and D12 (class-output dirs). D6 stays deleted.
"""
import argparse
import contextlib
import importlib.util
import json
import os
import re
import shlex
import shutil
import signal
import subprocess
import sys
import sysconfig

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

LIB = os.path.dirname(os.path.abspath(__file__))
HOOK_DIR = os.path.dirname(LIB)
sys.path.insert(0, LIB)
import config as config_lib  # noqa: E402
import contracts  # noqa: E402
import modules as modules_lib  # noqa: E402
import permissions as permissions_lib  # noqa: E402
import runner  # noqa: E402

# baseline.py answers D11; a module attribute so a test can stand a stub in its
# place and pin the contract rather than the implementation.
BASELINE_PY = os.path.join(LIB, "baseline.py")

# One run of an edit step slower than this is reported. The edit gate runs after
# every file the agent writes, so its cost is paid dozens of times a turn.
EDIT_LATENCY_WARN = 5.0

# How long a harness probe may take. The dispatcher short-circuits both probes
# before any gate runs, so this is only a bound on a hung interpreter.
PROBE_TIMEOUT = 60

# At most this many paths are listed in one detail block.
LIST_LIMIT = 8

# Shell words that are not programs on PATH, and words after which the next
# word is a command. Enough to read the first command of each `&&`/`;`/`|`
# segment; anything cleverer is the shell's job, and P3 only answers "is the
# program this names there".
BUILTINS = frozenset((
    ".", ":", "[", "alias", "bg", "break", "cd", "command", "continue", "echo", "eval", "exec",
    "exit", "export", "false", "fg", "getopts", "hash", "jobs", "kill", "printf", "pwd", "read",
    "readonly", "return", "set", "shift", "test", "times", "trap", "true", "type", "ulimit",
    "umask", "unalias", "unset", "wait", "local",
))
PREFIX_WORDS = frozenset(("if", "then", "else", "elif", "do", "while", "until", "!", "{", "(",
                          "exec", "command", "env", "nohup", "time", "fi", "done", "esac", "}"))
SKIP_SEGMENT = frozenset(("for", "case", "function"))
SEPARATORS = frozenset(("&&", "||", ";", "|", "&", "(", ")", ";;", "\n"))
REDIRECTS = frozenset(("<", ">", ">>", "<<", ">&", "<&", ">|", "&>"))
ASSIGNMENT = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*=")


# --- the report -------------------------------------------------------------

class Report:
    """The four kinds of line, counted, and the verdict they add up to."""

    def __init__(self):
        self.passes = 0
        self.fails = 0
        self.undetermined = 0
        self.warnings = 0

    @staticmethod
    def _line(mark, message, details):
        out = sys.stdout
        out.write("  %s  %s\n" % (mark, message))
        for detail in details:
            out.write("        %s\n" % detail)
        out.flush()

    def passed(self, message, *details):
        self._line("PASS", message, details)
        self.passes += 1

    def failed(self, message, *details):
        self._line("FAIL", message, details)
        self.fails += 1

    def unknown(self, message, *details):
        self._line("????", message, details)
        self.undetermined += 1

    def warn(self, message, *details):
        self._line("WARN", message, details)
        self.warnings += 1

    def verdict(self):
        """(final text, exit status)."""
        if self.fails == 0 and self.undetermined == 0:
            total = self.passes + self.warnings
            if self.warnings:
                return ("PASS — %d checks, %d warning%s.\n"
                        % (total, self.warnings, "" if self.warnings == 1 else "s")), 0
            return "PASS — %d checks.\n" % total, 0
        if self.fails == 0:
            return ("UNDETERMINED — %d passed, %d could not be decided.\n"
                    "Not a pass. An inability to ask the question is not an answer of no.\n"
                    % (self.passes, self.undetermined)), 2
        return ("FAIL — %d passed, %d failed, %d undetermined.\n"
                % (self.passes, self.fails, self.undetermined)), 1


def _plural(count, word, plural=None):
    return "%d %s" % (count, word if count == 1 else (plural or word + "s"))


def _listing(paths):
    shown = ["  " + p for p in paths[:LIST_LIMIT]]
    if len(paths) > LIST_LIMIT:
        shown.append("  ... and %d more" % (len(paths) - LIST_LIMIT))
    return shown


def _tail(text, lines=10):
    kept = [line for line in (text or "").rstrip("\n").split("\n") if line.strip()]
    return ["| " + line for line in kept[-lines:]]


def _git(root, *args):
    try:
        result = subprocess.run(["git", "-C", root] + list(args), stdout=subprocess.PIPE,
                                stderr=subprocess.PIPE)
    except OSError as error:
        return 127, "", str(error)
    return result.returncode, result.stdout.decode("utf-8", "replace"), result.stderr.decode("utf-8", "replace")


def build_stamp(root):
    """The build a consumer has, from the VERSION setup copied in; `unstamped` without one."""
    for candidate in (os.path.join(root, ".prism", "VERSION"), os.path.join(HOOK_DIR, "..", "VERSION"),
                      os.path.join(HOOK_DIR, "..", "..", "VERSION")):
        try:
            with open(candidate, encoding="utf-8") as handle:
                return "".join(handle.read().split()) or "unstamped"
        except OSError:
            continue
    return "unstamped"


def _python():
    """The interpreter PRISM uses: what the wrapper resolved, else this one."""
    return os.environ.get("PRISM_PY") or sys.executable


# --- P0, P1: the tools PRISM itself needs -------------------------------------

def check_python(report):
    """P0. The wrapper reports a missing interpreter; this one runs, so is it new enough?"""
    version = ".".join(str(part) for part in sys.version_info[:3])
    if sys.version_info < (3, 8):
        report.failed("Python %s is older than 3.8" % version,
                      "Every gate and the CLI need Python 3.8 or newer: %s" % sys.executable)
        return
    report.passed("Python %s runs (%s)" % (version, sys.executable))


def check_git(report, root):
    """P1. Modules and changed files come from git; without it no gate can scope anything."""
    if shutil.which("git") is None:
        report.failed("git is not on PATH",
                      "PRISM finds modules and changed files through git; no gate can run without it.")
        return False
    status, out, error = _git(root, "rev-parse", "--is-inside-work-tree")
    if status != 0 or out.strip() != "true":
        report.failed("%s is not a git work tree" % root,
                      "PRISM finds modules and changed files through git, so it can only be installed",
                      "into a git repository: git init, or run this from inside the checkout.")
        return False
    _, version, _ = _git(root, "--version")
    report.passed("%s; the root is a git work tree" % (version.strip() or "git"))
    return True


# --- P2: prism.yml ------------------------------------------------------------

def check_config(report, root, required):
    """P2. The Config, or None. `required` is False at preflight, before setup writes the file."""
    path = os.path.join(root, config_lib.DEFAULT_PATH)
    if not os.path.isfile(path):
        if required:
            report.failed("there is no .prism/prism.yml",
                          "Every gate reads it, and blocks without it. It is the file that says what",
                          "PRISM runs here; setup writes it (see .prism/CONFIG.md).",
                          "The checks that read it were not run.")
        else:
            report.passed("no .prism/prism.yml yet — it is validated, with its commands, once written")
        return None
    try:
        config = config_lib.load(root=root)
    except config_lib.ConfigError as error:
        report.failed(".prism/prism.yml is not valid (%s)" % _plural(len(error.errors), "problem"),
                      *(list(error.errors) + ["Every gate blocks until it is. The checks that read it were not run."]))
        return None
    counts = ", ".join("%d at %s" % (len(config.gates[g]), g) for g in config_lib.GATES if config.gates[g])
    if counts:
        report.passed(".prism/prism.yml is valid: %s" % counts)
    else:
        # The manual install's skeleton (ADR 0034): every gate is in place and
        # passes at once, so the PASS must say that nothing is checked.
        report.passed(".prism/prism.yml is valid")
        report.warn("no steps yet: no gate checks anything",
                    "The hooks run and pass at once. Add one in .prism/prism.yml (see .prism/CONFIG.md), "
                    "then run ./prism doctor.")
    return config


# --- P3: every command resolves -------------------------------------------------

def _commands(config):
    """(label, command) for every command prism.yml names."""
    out = []
    for step in config.steps():
        label = "%s/%s" % (step.gate, step.name)
        out.append(("%s run" % label, step.run))
        if step.fix:
            out.append(("%s fix" % label, step.fix))
        if isinstance(step.baseline, dict) and step.baseline.get("record"):
            out.append(("%s baseline.record" % label, step.baseline["record"]))
    if config.dependents:
        out.append(("modules.dependents", config.dependents))
    if config.coverage_produce:
        out.append(("coverage.produce", config.coverage_produce))
    return out


def _expand_vars(word, env):
    def replace(match):
        name = match.group(1) or match.group(2)
        return env.get(name, match.group(0))
    return re.sub(r"\$\{([A-Za-z_][A-Za-z0-9_]*)\}|\$([A-Za-z_][A-Za-z0-9_]*)", replace, word)


def command_words(command):
    """The first word of each simple command in `command`, in order.

    Placeholders are left as they are; the caller passes over a word holding
    one, because which program it names is decided per run.
    """
    try:
        lexer = shlex.shlex(command, posix=True, punctuation_chars=True)
        lexer.whitespace_split = True
        tokens = list(lexer)
    except ValueError:
        return None  # unbalanced quotes; config check would not have passed it, but say nothing
    words = []
    at_start = True
    skip_next = False
    skipping_segment = False
    for token in tokens:
        if token in SEPARATORS:
            at_start = True
            skipping_segment = False
            continue
        if skipping_segment:
            continue
        if skip_next:
            skip_next = False
            continue
        if not at_start:
            continue
        if token in REDIRECTS:
            skip_next = True
            continue
        if ASSIGNMENT.match(token) or token in PREFIX_WORDS:
            continue
        if token in SKIP_SEGMENT:
            skipping_segment = True
            continue
        words.append(token)
        at_start = False
    return words


def resolve_problem(word, root, env, after_cd):
    """None when the program `word` names can be run from the root, else why not."""
    if "{" in word:
        return None  # a placeholder: the program is chosen per module or file
    if "$" in word:
        word = _expand_vars(word, env)
        if "$" in word:
            return None  # a variable only the step's shell knows
    if word in BUILTINS:
        return None
    if "/" in word or (os.name == "nt" and "\\" in word):
        if after_cd and not os.path.isabs(word):
            return None  # relative to a folder the command changed into
        path = word if os.path.isabs(word) else os.path.join(root, word)
        if not os.path.isfile(path):
            return "`%s` does not exist" % word
        if os.name != "nt" and not os.access(path, os.X_OK):
            return "`%s` is not executable (chmod +x %s, and commit the mode)" % (word, word)
        return None
    if shutil.which(word, path=env.get("PATH")) is None:
        return "`%s` is not on PATH" % word
    return None


def check_commands(report, root, config):
    """P3. A command naming a program that is not there fails every run with `not found`."""
    env = dict(os.environ)
    env.setdefault("PRISM_PY", _python())
    problems = []
    total = 0
    for label, command in _commands(config):
        words = command_words(command)
        if not words:
            continue
        total += 1
        after_cd = False
        for word in words:
            problem = resolve_problem(word, root, env, after_cd)
            if problem:
                problems.append((label, command, problem))
                break
            if word == "cd":
                after_cd = True
    for label, command, problem in problems:
        report.failed("%s: %s" % (label, problem),
                      "command: %s" % command,
                      "Every run of it would fail with `not found`, which the gate reports as the step",
                      "failing. Install the tool, or fix the command in .prism/prism.yml.")
    if not problems:
        report.passed("every command in prism.yml names a program that is there (%s)"
                      % _plural(total, "command"))


# --- P5, D8: the harness ------------------------------------------------------

def load_manifest(root):
    """(path, harnesses) from adapters/harnesses.json, or (None, None)."""
    for candidate in (os.path.join(root, ".prism", "adapters", "harnesses.json"),
                      os.path.join(HOOK_DIR, "..", "adapters", "harnesses.json")):
        if os.path.isfile(candidate):
            try:
                with open(candidate, encoding="utf-8") as handle:
                    return candidate, json.load(handle)["harnesses"]
            except (OSError, ValueError, KeyError, TypeError):
                return candidate, None
    return None, None


def _supported(rows):
    return "Supported: %s." % ", ".join(sorted(rows) if rows else config_lib.HARNESSES)


def harness_readiness(report, root, name):
    """P5. What can be known about a harness before anything is written.

    A harness can be installed, configured correctly, and gate nothing, and
    every observed cause is silent: not signed in, hooks not trusted, plugin
    not loaded, a repo-local file ignored. What can honestly be checked here is
    whether its CLI exists and what its delivery is known to do; the sign-in
    and the trust grant live outside the repository and are named, not checked.
    """
    _, rows = load_manifest(root)
    if rows is None:
        report.unknown("cannot check harness readiness", "No readable adapters/harnesses.json beside this script.")
        return
    row = rows.get(name)
    if not isinstance(row, dict):
        report.failed("'%s' is not a supported harness" % name, _supported(rows))
        return
    cli = row.get("cli")
    if cli and shutil.which(cli) is None:
        # A warning, not a refusal: setup may run from one harness for another,
        # and the gates do not care which agent installed them.
        report.warn("%s: '%s' is not on PATH here" % (name, cli),
                    "Not a blocker: the gates do not care which agent installed them.",
                    "But nothing fires until %s runs in this repository." % name)
    elif cli:
        report.passed("%s: '%s' is on PATH" % (name, cli))
    if row.get("tier") == 2:
        # PASS: tier 2 is a supported, documented install. A doctor that fails
        # a supported configuration is a doctor people learn to ignore.
        report.passed("%s is tier 2 — its in-turn gate will NOT be active" % name,
                      *([row["inert_reason"]] if row.get("inert_reason") else []),
                      "The registration is still installed, inert. NOTHING VERIFIES A PUSH",
                      "on this harness: run ./prism run turn and ./prism run push yourself",
                      "before you push. This is a supported install, not a failure.")
    if row.get("requires_trust") is True:
        # PASS here, UNDETERMINED after the install: the grant happens after
        # setup, so it is no reason to refuse installing.
        report.passed("%s registers hooks that are inert until the project is trusted" % name,
                      "Not a blocker for installing. Registration is not enforcement:",
                      "grant the trust after setup, then re-run prism-doctor, which",
                      "reports this as UNDETERMINED until you confirm the gates fire.")


PRISM_GATE = re.compile(r"prism-hook\b.*?--gate\s+([A-Za-z0-9_-]+)")


def _hook_commands(node):
    """Every `command` string in a hook registration, whatever its harness's shape."""
    if isinstance(node, dict):
        found = [node["command"]] if isinstance(node.get("command"), str) else []
        return found + [c for v in node.values() if isinstance(v, (dict, list)) for c in _hook_commands(v)]
    if isinstance(node, list):
        return [c for v in node for c in _hook_commands(v)]
    return []


def _shell_hook_timeouts(node):
    """The timeout of every hook that runs `--gate push`, None where none is set."""
    if isinstance(node, dict):
        command = node.get("command") or node.get("bash")
        match = PRISM_GATE.search(command) if isinstance(command, str) else None
        found = []
        if match and match.group(1) == "push":
            value = node.get("timeout", node.get("timeoutSec"))
            found.append(value if isinstance(value, (int, float)) and not isinstance(value, bool) else None)
        return found + [t for v in node.values() if isinstance(v, (dict, list)) for t in _shell_hook_timeouts(v)]
    if isinstance(node, list):
        return [t for v in node for t in _shell_hook_timeouts(v)]
    return []


def _dispatcher_gates(dispatcher):
    """The gates the INSTALLED dispatcher has: normalise.py beside it lists them. None if unreadable."""
    try:
        spec = importlib.util.spec_from_file_location(
            "prism_installed_normalise", os.path.join(os.path.dirname(dispatcher), "normalise.py"))
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        return tuple(module.GATES)
    except (OSError, ImportError, AttributeError, SyntaxError):
        return None


def _unknown_gate(command, gates):
    match = PRISM_GATE.search(command) if gates else None
    return match.group(1) if match and match.group(1) not in gates else None


def _run_dispatcher(dispatcher, harness, gate, stdin_text):
    try:
        result = subprocess.run([runner.shell(), dispatcher, "--harness", harness, "--gate", gate],
                                input=stdin_text.encode("utf-8"), stdout=subprocess.PIPE,
                                stderr=subprocess.PIPE, timeout=PROBE_TIMEOUT)
    except (OSError, subprocess.TimeoutExpired) as error:
        return None, str(error)
    return result.returncode, result.stdout.decode("utf-8", "replace")


def check_harness(report, root, name):
    """D8. REGISTRATION IS NOT ENFORCEMENT.

    Three separate things, failing independently: the registration exists and
    names the dispatcher, which is there; the dispatcher DENIES an event it
    must refuse and ALLOWS in the vocabulary its harness reads; and the
    harness's own caveat (fail-closed key, trust grant, tier 2) is honoured.
    What this does not claim is that the harness calls the command: only the
    harness can show that.
    """
    if not name:
        report.passed("no harness adapter selected — NO GATE RUNS AUTOMATICALLY",
                      "The gates are installed and runnable by hand: ./prism run turn, ./prism run push.",
                      "Nothing invokes them for you. Set `harness` in .prism/prism.yml to register them.")
        return
    _, rows = load_manifest(root)
    if rows is None:
        report.unknown("no readable adapters/harnesses.json",
                       "Cannot tell what '%s' is supposed to have installed." % name)
        return
    row = rows.get(name)
    if not isinstance(row, dict):
        report.failed("'%s' is not a supported harness" % name, _supported(rows),
                      "Set `harness` in .prism/prism.yml to one of those, or remove it.")
        return
    registration = row.get("registration") or ""
    reg_path = os.path.join(root, registration)

    # 1 -- present, parses, names the dispatcher, which is installed.
    if not os.path.isfile(reg_path):
        report.failed("%s: no %s" % (name, registration),
                      "The adapter was selected but its hook registration never landed.",
                      "Re-run setup, or remove `harness` from .prism/prism.yml if that was deliberate.")
        return
    try:
        with open(reg_path, encoding="utf-8") as handle:
            text = handle.read()
        document = json.loads(text)
    except (OSError, ValueError):
        report.failed("%s: %s is not valid JSON" % (name, registration),
                      "The harness will ignore it silently.")
        return
    if "prism-hook" not in text:
        report.failed("%s: %s does not call prism-hook" % (name, registration),
                      "Whatever it registers, it is not PRISM's gates.")
        return
    dispatcher = os.path.join(root, ".prism", "adapters", "lib", "prism-hook")
    if not os.path.isfile(dispatcher):
        report.failed("%s: %s points at a dispatcher that is not installed" % (name, registration),
                      "Expected .prism/adapters/lib/prism-hook",
                      "The hooks are registered and every one of them will fail to run.")
        return

    # 1b -- every gate a hook names is one the dispatcher has. An install over
    # an older PRISM left 0.x's `ktlint` and `stop` beside the 1.0 hooks, and
    # the dispatcher answered them with exit 2: a Stop hook that re-prompted
    # the agent until Claude Code's cap. It allows them now; they still go.
    gates = _dispatcher_gates(dispatcher)
    stale = [c for c in _hook_commands(document) if _unknown_gate(c, gates)]
    if stale:
        report.failed("%s: %s registers %s, which this PRISM does not have"
                      % (name, registration, ", ".join("--gate " + _unknown_gate(c, gates) for c in stale)),
                      "An older PRISM registered them. Delete each of these hooks:",
                      *["  " + c for c in stale])
        return

    # 2 -- fail-closed where the harness allows on a failed hook. Measured on
    # Cursor: an identical crashing hook allows the command without the key
    # and blocks it with the key set.
    key = row.get("fail_closed_key")
    if key:
        hooks = document.get("hooks", {}) if isinstance(document, dict) else {}
        entries = [e for v in (hooks.values() if isinstance(hooks, dict) else []) if isinstance(v, list) for e in v]
        closed = sum(1 for e in entries if isinstance(e, dict) and e.get(key) is True)
        if closed != len(entries) or not entries:
            report.failed("%s: %d of %d hooks set %s" % (name, closed, len(entries), key),
                          "This harness ALLOWS the action when a hook fails or times out.",
                          "Every gate hook must set \"%s\": true, or the gate" % key,
                          "is bypassed by any crash — silently, and looking green.")
            return

    # 2b -- the shell hook has the time PRISM's deadline assumes. The
    # dispatcher stops 30 s before `shell_hook_timeout`, because a harness that
    # times a hook out may let the command through (Codex, measured
    # 2026-12-01). A registration edited to give it less puts the harness's kill
    # before PRISM's own answer. Equal is silent; more only over-blocks.
    expected = row.get("shell_hook_timeout")
    if row.get("gate_active") and isinstance(expected, int):
        for timeout in _shell_hook_timeouts(document):
            if timeout is None:
                report.warn("%s: the shell hook in %s sets no timeout" % (name, registration),
                            "The harness's default applies, and PRISM's deadline assumes %d s." % expected,
                            "Set \"timeout\": %d on the hook that runs --gate push." % expected)
            elif timeout < expected:
                report.failed("%s: the shell hook in %s has %s s, below the %d s PRISM plans for"
                              % (name, registration, timeout, expected),
                              "PRISM stops %d s in; the harness kills the hook at %s s, before PRISM answers,"
                              % (expected - 30, timeout),
                              "and a harness that times a hook out may let the command through.",
                              "Set \"timeout\": %d on the hook that runs --gate push." % expected)
                return
            elif timeout > expected:
                report.passed("%s: the shell hook has %s s; PRISM still stops at %d s"
                              % (name, timeout, expected - 30),
                              "Raised above the %d s PRISM ships, which is harmless: PRISM answers first."
                              % expected)

    # 3 -- the chain DENIES. Deliberately not JSON: an unreadable event is the
    # case the dispatcher must refuse. A denial reaches the harness either as
    # exit 2 or as a document (deny_shape names the key), so either counts.
    status, out = _run_dispatcher(dispatcher, name, "push", "prism-doctor: not a hook event")
    denied = status == 2
    deny_shape = row.get("deny_shape")
    if not denied and deny_shape and status is not None:
        try:
            denied = json.loads(out).get(deny_shape) == "deny"
        except (ValueError, AttributeError):
            denied = False
    if not denied:
        report.failed("%s: the registered command did not deny an unreadable event" % name,
                      "It must exit 2, or say so in the document %s reads. It did" % name,
                      "neither, which means a hook that fires would allow whatever it was",
                      "asked about. Run it by hand to see why:",
                      "  echo '{}' | sh .prism/adapters/lib/prism-hook --harness %s --gate push" % name)
        return

    # 4 -- and it ALLOWS, in the shape this harness reads. A document harness
    # with fail-closed set treats an empty allow as a failed hook: a gate that
    # denies correctly and cannot say yes is a wall. The payload carries
    # nothing the edit gate reads, so the dispatcher answers before any gate.
    if row.get("allow_shape"):
        status, out = _run_dispatcher(dispatcher, name, "edit", "{}")
        if status is None or not out.strip():
            report.failed("%s: the gate chain's ALLOW prints nothing" % name,
                          "%s decides from a JSON document on stdout, so an empty" % name,
                          "allow is a FAILED hook rather than a permission. With the",
                          "fail-closed key set that blocks every action the gate was",
                          "perfectly happy with.",
                          "  printf '{}' | sh .prism/adapters/lib/prism-hook --harness %s --gate edit" % name)
            return
        try:
            json.loads(out)
        except ValueError:
            report.failed("%s: the gate chain's ALLOW is not valid JSON" % name,
                          "%s cannot read it, so it counts as a failed hook." % name,
                          "Got: %s" % out.strip())
            return

    if row.get("gate_active") is True:
        report.passed("%s: hooks registered; the chain denies when it must and allows in %s's own vocabulary"
                      % (name, name))
    else:
        report.passed("%s: tier 2 — in-turn gate NOT ACTIVE, nothing verifies a push" % name,
                      "Run ./prism run turn and ./prism run push yourself before you push.")
    if row.get("requires_trust") is True:
        report.unknown("%s: hooks are registered, but the trust grant cannot be observed" % name,
                       "%s treats a project-local registration as inert until the" % name,
                       "project layer is trusted. Everything above proves the chain works;",
                       "none of it proves %s will call it." % name,
                       "Grant the trust, then confirm a gate actually fires before you",
                       "rely on this install.")


# --- D7: the base branch -----------------------------------------------------

def check_base_branch(report, root, config):
    """D7. The turn gate scopes against it, and blocks when it cannot resolve it."""
    override = os.environ.get("PRISM_BASE_BRANCH")
    branch = override or config.base_branch
    origin = " (PRISM_BASE_BRANCH overrides prism.yml)" if override else ""
    for ref in (branch, "origin/" + branch):
        status, out, _ = _git(root, "merge-base", ref, "HEAD")
        if status == 0 and out.strip():
            report.passed("baseBranch `%s` resolves%s%s" % (branch, "" if ref == branch else " as " + ref, origin))
            return
    report.failed("baseBranch `%s` does not resolve in this repository%s" % (branch, origin),
                  "Tried %s and origin/%s against HEAD. The turn gate compares the branch" % (branch, branch),
                  "against it, so every turn gate will block until it resolves.",
                  "Set baseBranch in .prism/prism.yml to a branch that exists (git branch -a), or fetch it.")


# --- D10: posture -------------------------------------------------------------

def check_posture(report, config, found):
    """D10. A posture naming a step or module that does not exist decides nothing, silently."""
    names = set(config.step_names())
    if config.coverage_report:
        names.add("coverage")
    bad = 0
    for name in sorted(config.posture_steps):
        if name not in names:
            report.failed("posture.steps names `%s`, which no gate has" % name,
                          "It decides nothing. Fix the name, or remove it.")
            bad += 1
    for module, steps in sorted(config.posture_modules.items()):
        if found is None:
            report.unknown("cannot check posture.modules `%s`: the modules could not be found" % module)
            bad += 1
        elif found.named(module) is None:
            report.failed("posture.modules names `%s`, which is not a module here" % module,
                          "Modules here: %s" % ", ".join(m.name for m in found.modules[:LIST_LIMIT]),
                          "It decides nothing. Fix the name (as modules.naming spells it), or remove it.")
            bad += 1
        for name in sorted(steps):
            if name not in names:
                report.failed("posture.modules.%s names `%s`, which no gate has" % (module, name),
                              "It decides nothing. Fix the name, or remove it.")
                bad += 1
    if bad:
        return
    observe = sorted(n for n in names if config.posture_for(n) == "observe")
    enforce = sorted(n for n in names if config.posture_for(n) == "enforce")
    if config.posture_default == "enforce":
        summary = "every step enforces" if not observe else "default enforce; observe: %s" % ", ".join(observe)
    else:
        summary = "every step observes" if not enforce else "default observe; enforce: %s" % ", ".join(enforce)
    if config.posture_modules:
        summary += "; per-module overrides in %s" % _plural(len(config.posture_modules), "module")
    report.passed("posture: %s" % summary, *(["./prism status names what blocks, per module and step."]
                                              if observe or config.posture_modules else []))


# --- D13: modules -------------------------------------------------------------

def tracked_files(root):
    status, out, _ = _git(root, "ls-files", "-z")
    if status != 0:
        return []
    return sorted(p for p in out.split("\0") if p)


def check_modules(report, root, config, tracked):
    """D13. The modules are found, and the files per-module steps check lie in one.

    A changed file in no submodule re-checks every module. That is right for a
    version catalog or a convention plugin, and costly for code that was meant
    to be a module's, so the files it applies to are listed.
    """
    try:
        found = modules_lib.discover(root, config)
    except modules_lib.ModuleError as error:
        report.failed("modules: none found", str(error))
        return None
    if not config.find:
        report.passed("modules: the repository is one module (prism.yml has no `modules.find`)")
        return found
    if not found.has_submodules:
        report.passed("modules: only the root holds %s, so the repository is one module" % config.find)
        return found
    per_module = [s for s in config.steps() if s.mode in ("module", "modules")]
    count = _plural(len(found.modules), "module")
    if not per_module:
        report.passed("modules: %s found by %s; no step runs per module" % (count, config.find))
        return found
    stray = [p for p in tracked if found.owner(p) is None
             and any(modules_lib.matches(p, s.files) for s in per_module)]
    if stray:
        report.warn("modules: %s that per-module steps check lie in no module; a change to one re-checks every module"
                    % _plural(len(stray), "tracked file"),
                    *(_listing(stray)
                      + ["Intended for files every module builds with (a version catalog, build-logic).",
                         "If these are code, put them in a module, or narrow the step's `files`."]))
    else:
        report.passed("modules: %s found by %s; every file a per-module step checks lies in one"
                      % (count, config.find))
    return found


# --- D11: baselines -----------------------------------------------------------

COUNT_LINE = re.compile(r"^suppressed=(\d+) files=(\d+) unreadable=(\d+)")
IGNORED_FIELD = re.compile(r"\bignored=(\d+)")


def check_baselines(report, root, config):
    """D11. How much the tools' own baselines suppress: how far this is from enforcing everything."""
    if not os.path.isfile(BASELINE_PY):
        report.unknown("cannot count the baselines: %s is missing" % os.path.relpath(BASELINE_PY, HOOK_DIR))
        return
    try:
        result = subprocess.run([_python(), BASELINE_PY, "count", "--root", root],
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=300)
    except (OSError, subprocess.TimeoutExpired) as error:
        report.unknown("cannot count the baselines: %s" % error)
        return
    out = result.stdout.decode("utf-8", "replace")
    err = result.stderr.decode("utf-8", "replace").strip()
    first = out.split("\n", 1)[0].strip()
    observes = config.posture_default == "observe" or "observe" in config.posture_steps.values() or any(
        "observe" in steps.values() for steps in config.posture_modules.values())
    if result.returncode == 1:
        report.failed("a baseline does not parse",
                      *((err.splitlines()[:3] if err else [])
                        + ["A tool fails its analysis on an invalid baseline, so this is a broken",
                           "build rather than an empty baseline. Which file it is:  ./prism baseline count"]))
        return
    if result.returncode == 3:
        report.passed("baselines: nothing suppressed (no baseline file)",
                      *(["Every step can enforce: ./prism promote --all"] if observes else []))
        return
    match = COUNT_LINE.match(first)
    if result.returncode != 0 or not match:
        report.unknown("cannot count the baselines (baseline count exited %d)" % result.returncode,
                       *(_tail(err or out, 3)))
        return
    suppressed, files, unreadable = (int(g) for g in match.groups())
    ignored = IGNORED_FIELD.search(first)
    if ignored and int(ignored.group(1)):
        report.warn("baselines: %s of %d suppressed findings are in files git ignores"
                    % (ignored.group(1), suppressed),
                    "That is generated code, such as build/: no one edits it, and its findings",
                    "come back whenever it is regenerated. Exclude those folders from the tool,",
                    "then delete that baseline and record it again:  ./prism baseline record")
    details = []
    if unreadable:
        details.append("%s in a format PRISM cannot read: counted as present, not as zero."
                       % _plural(unreadable, "file"))
    if suppressed == 0 and not unreadable:
        if observes:
            details.append("Nothing left to burn down. Turn enforcement on: ./prism promote --all")
        report.passed("baselines: nothing suppressed (%s, empty)" % _plural(files, "file"), *details)
        return
    details += ["Present at install, they do not block; a NEW finding of the same rule does.",
                "By rule, worst first:  ./prism baseline group"]
    report.passed("baselines: %d suppressed, in %s" % (suppressed, _plural(files, "file")), *details)


# --- D5: proofs ---------------------------------------------------------------

# The planting helpers live with the contracts, which plant the same samples.
plan_step = contracts.plan_step
_plant, _unplant, _inside = contracts.plant, contracts.unplant, contracts.inside
_cleanup_on_signal = contracts.cleanup_on_signal


def _one_module(step, relative, found):
    """What a proof in a repository of several modules proves: its own module.

    A proof is one planted file, so it is run in the module that owns it. Every
    other module runs the same command, but nothing has shown it catches a
    finding there (its own config could turn the rule off), and the line says
    so rather than reading as proof for all of them.
    """
    if not found.has_submodules or step.mode == "repo":
        return ""
    owner = found.owner(relative)
    others = len(found.modules) - 1
    if owner is None or others < 1:
        return ""
    return " in %s only; the %d other module%s run%s the same command, not proven" % (
        owner.name, others, "" if others == 1 else "s", "s" if others == 1 else "")


def run_proof(report, root, step, found, measure):
    """D5 for one step, from the contracts' measurement: the bad sample must be reported."""
    label = "%s/%s" % (step.gate, step.name)
    proof = step.proof
    relative, expect = proof["file"], proof["expect"]
    if measure.problem is not None:
        kind, detail = measure.problem
        if kind == "outside":
            report.failed("proof %s: `%s` is not a path inside the repository" % (label, relative),
                          "proof.file is planted relative to the root; use a path like src/PrismProof.kt.")
        elif kind == "exists":
            report.unknown("proof %s: refusing to overwrite %s" % (label, relative),
                           "It already exists, and the doctor never replaces a file. Remove it, or point",
                           "proof.file at a path that is free, and re-run.")
        else:
            report.failed("proof %s: the gate would never run this step for %s" % (label, relative),
                          detail[:1].upper() + detail[1:] + ", so the proof proves nothing.",
                          "Point proof.file at a file the step's `files` match, inside a module.")
        return
    timeout = runner.DEFAULT_TIMEOUTS.get(step.gate)
    outcome = measure.planted
    commands = ["ran: %s" % inv.command for inv in measure.plan.invocations[:3]]
    if outcome.failed is None:
        report.failed("proof %s: the step passed with the bad snippet in place" % label,
                      *(["planted %s; every command exited 0." % relative] + commands
                        + ["This step would let the same problem through. Check that the tool reads",
                           "that file (its includes, source sets, config), and that `content` is a",
                           "finding the tool reports."]))
        return
    inv, result = outcome.failed
    ran = "ran: %s" % inv.command
    if result.timed_out:
        report.failed("proof %s: the step ran past its %d s limit with the proof in place" % (label, timeout),
                      ran, "At the %s gate it fails the same way on every run." % step.gate)
        return
    if result.status in (126, 127):
        report.failed("proof %s: the step's command could not be run (exit %d)" % (label, result.status),
                      *([ran] + _tail(result.output, 5)))
        return
    if expect in result.output:
        report.passed("proof %s: the planted snippet was caught (%s)%s"
                      % (label, expect, _one_module(step, relative, found)))
        return
    report.failed("proof %s: the step ran but did not report %s" % (label, expect),
                  *([ran, "It exited %d, and its output does not contain `%s`:" % (result.status, expect)]
                    + _tail(result.output)
                    + ["Either the tool failed for another reason, or `expect` is not what it prints",
                       "for this snippet."]))


def check_proofs(report, root, config, found, measured=None):
    """D5. Every step with a proof is proven live; the rest are named as not proven."""
    if measured is None and found is not None:
        measured = contracts.measure_all(root, config, found)
    unproven = []
    for step in config.steps():
        if not step.proof:
            unproven.append("%s/%s" % (step.gate, step.name))
            continue
        if found is None:
            report.unknown("proof %s/%s: not run, because the modules could not be found" % (step.gate, step.name))
            continue
        run_proof(report, root, step, found, measured["%s/%s" % (step.gate, step.name)])
    if unproven:
        report.warn("not proven live: %s" % ", ".join(unproven),
                    "These steps have no `proof`, so nothing shows they catch anything: a step that",
                    "checks nothing and exits 0 looks exactly like a clean repository. Add",
                    "`proof: {file, content, expect}` to each (see .prism/CONFIG.md).")


# --- D18: contracts ----------------------------------------------------------------

def check_contracts(report, root, config, found, measured):
    """D18. The contracts (.prism/CONTRACTS.md), from the same runs as D5, recorded in .prism/contracts.json.

    A blocking contract failed by a step PRISM added FAILs: PRISM suggests only
    tools that met them. Failed by the project's own tool, it is a caveat: WARN,
    and named again when that step fails at a gate.
    """
    if found is None:
        report.unknown("contracts: not measured, because the modules could not be found")
        return
    previous = contracts.load(root)
    for label, m in sorted(measured.items()):
        if m.problem is not None:
            continue  # D5 says why the proof could not run
        origin = contracts.origin_of(previous, label)
        met = [cid for cid in contracts.STEP_CONTRACTS if m.verdicts[cid][0] == contracts.PASS]
        skipped = ["%s skip (%s)" % (cid, m.verdicts[cid][1][0]) for cid in contracts.STEP_CONTRACTS
                   if m.verdicts[cid][0] == contracts.SKIP]
        failed = [cid for cid in contracts.STEP_CONTRACTS if m.verdicts[cid][0] == contracts.FAIL]
        if met or skipped:
            report.passed("contracts %s: %s%s" % (label, "%s met" % " ".join(met) if met else "none met",
                                                   "; " + "; ".join(skipped) if skipped else ""))
        for cid in failed:
            title, sentence, severity = contracts.CONTRACTS[cid]
            details = ["The contract: %s." % sentence] + m.verdicts[cid][1]
            if origin == "added" and severity == "block":
                report.failed("contract %s on %s: %s" % (cid, label, title),
                              *(details + ["PRISM added this tool, and suggests only tools that meet it: "
                                           "this is PRISM's fault to fix. See .prism/CONTRACTS.md."]))
            elif origin == "added":
                report.warn("contract %s on %s: %s" % (cid, label, title),
                            *(details + ["See .prism/CONTRACTS.md."]))
            elif origin == "chosen":
                report.warn("caveat %s on %s: %s" % (cid, label, title),
                            *(details + ["You chose this tool knowing it %s; PRISM keeps it as it is."
                                         % contracts.DOWNSIDE[cid].replace("it ", "", 1),
                                         "When this step fails at a gate, its message names this caveat."]))
            else:
                report.warn("caveat %s on %s: %s" % (cid, label, title),
                            *(details + ["This is your project's own tool, so PRISM keeps it as it is. When this",
                                         "step fails at a gate, its message names this caveat."]))
    for name, (verdict, detail, gates) in sorted(contracts.agreement(measured).items()):
        if verdict == contracts.PASS:
            report.passed("contract S5 on %s: %s agree" % (name, gates))
        else:
            report.warn("contract S5 on %s: %s disagree" % (name, gates),
                        *(["The contract: %s." % contracts.CONTRACTS["S5"][1]] + detail))
    gaps = contracts.zero_floors(config, found)
    if gaps:
        report.warn("contract V3: coverage is not checked in %s (floor 0)" % ", ".join(gaps),
                    "The contract: %s." % contracts.CONTRACTS["V3"][1],
                    "Measure one, then lift its floor:  ./prism coverage --raise <module>")
    contracts.record(root, measured, gaps)


# --- D14: edit latency ----------------------------------------------------------

def check_edit_latency(report, root, config, found, tracked):
    """D14. One timed run (no fix) of each edit step, on a tracked file it matches."""
    for step in config.gates["edit"]:
        label = "edit/%s" % step.name
        sample = next((p for p in tracked if modules_lib.matches(p, step.files)), None)
        if sample is None:
            report.warn("%s: no tracked file matches %s, so its time per edit was not measured"
                        % (label, ", ".join(step.files or ["any file"])))
            continue
        if found is None:
            report.unknown("%s: not timed, because the modules could not be found" % label)
            continue
        the_plan = plan_step(step, sample, found)
        for inv in the_plan.invocations:
            inv.fix = None  # timed as a check only: a fix would change a tracked file
        if not the_plan.invocations:
            report.unknown("%s: the gate would run nothing for %s, so nothing was timed" % (label, sample))
            continue
        timeout = runner.DEFAULT_TIMEOUTS["edit"]
        outcome = runner.execute(the_plan, root, timeout=timeout)
        seconds = sum(result.seconds for _, result in outcome.results)
        last = outcome.results[-1][1] if outcome.results else None
        if last is not None and last.timed_out:
            report.failed("%s: one run took longer than the edit gate's %d s limit (on %s)" % (label, timeout, sample),
                          "At the edit gate that fails after every file the agent writes. Move it to",
                          "`turn`, or make it check only {file}.")
            continue
        details = []
        if outcome.failed is not None:
            details.append("It exited %d on %s; the edit gate would block the next edit to that file."
                           % (outcome.failed[1].status, sample))
        if seconds > EDIT_LATENCY_WARN:
            report.warn("%s: %.1f s per edit (timed on %s)" % (label, seconds, sample),
                        *(details + ["Over %g s. The edit gate runs this after every file the agent writes;"
                                     % EDIT_LATENCY_WARN,
                                     "a step this slow belongs at `turn`, or should be narrowed with `files`."]))
        else:
            report.passed("%s: %.1f s per edit (timed on %s)" % (label, seconds, sample), *details)


# --- D16: YAML editing ----------------------------------------------------------

def _externally_managed():
    """PEP 668: this Python refuses `pip install --user`. Read from its marker file."""
    try:
        return os.path.isfile(os.path.join(sysconfig.get_path("stdlib"), "EXTERNALLY-MANAGED"))
    except (KeyError, TypeError):
        return False


def _pip_works():
    try:
        result = subprocess.run([_python(), "-m", "pip", "--version"], stdout=subprocess.PIPE,
                                stderr=subprocess.PIPE, timeout=60)
    except (OSError, subprocess.TimeoutExpired):
        return False
    return result.returncode == 0


VENV_HINT = ("python3 -m venv ~/.prism-venv && ~/.prism-venv/bin/python -m pip install ruamel.yaml, "
             "then run PRISM with PRISM_PYTHON=~/.prism-venv/bin/python")


def check_yaml_editing(report):
    """D16. Never a FAIL: the gates only read prism.yml. Without ruamel.yaml, CLI edits drop comments."""
    import yamledit
    if yamledit.ruamel_available():
        report.passed("YAML editing: ruamel.yaml is importable; ./prism keeps prism.yml's comments when it edits")
        return
    lead = ["./prism edits to prism.yml (promote, coverage floors, baseBranch) will remove its",
            "comments and normalise its layout. The gates do not need it; only the CLI's edits do."]
    if _externally_managed() or not _pip_works():
        why = ("This Python is managed by the system (PEP 668) and refuses pip --user."
               if _externally_managed() else "pip does not run for this Python.")
        report.warn("YAML editing: ruamel.yaml is not importable by %s" % _python(),
                    *(lead + [why, "Install it in a private venv:", "  " + VENV_HINT]))
        return
    report.warn("YAML editing: ruamel.yaml is not importable by %s" % _python(),
                *(lead + ["Install it:  %s" % yamledit.INSTALL_HINT]))

# --- D17: protected files -----------------------------------------------------------

def check_protected(report, root, config, name):
    """D17. Does anything ask before the agent changes prism.yml, `protect:` or a baseline?

    Only Claude Code has a per-path ask rule, so only there is protection
    written: `permissions.ask` Edit rules for the Edit and Write tools, and the
    `protect` hook for shell commands. Everywhere else the honest answer is
    that nothing asks, and this says so rather than staying quiet.
    """
    if not name:
        report.warn("no harness: nothing asks before protected files are edited")
        return
    fragment, reason = permissions_lib.render(name, config)
    if fragment is None:
        report.warn("protected files are NOT protected on %s: %s" % (name, reason))
        return
    count = len(permissions_lib.patterns(config))
    rules = fragment["permissions"]["ask"]
    settings_path = os.path.join(root, ".claude", "settings.json")
    try:
        with open(settings_path, encoding="utf-8") as handle:
            settings = json.load(handle)
    except (OSError, ValueError):
        report.failed("protected files: .claude/settings.json is missing or not valid JSON",
                      "Nothing asks before %s are edited." % _plural(count, "protected pattern"),
                      "Merge into .claude/settings.json:",
                      "  " + json.dumps(fragment))
        return
    settings = settings if isinstance(settings, dict) else {}
    permissions = settings.get("permissions") if isinstance(settings.get("permissions"), dict) else {}
    ask = permissions.get("ask") if isinstance(permissions.get("ask"), list) else []
    missing = [rule for rule in rules if rule not in ask]
    hooked = False
    hooks = settings.get("hooks") if isinstance(settings.get("hooks"), dict) else {}
    for entry in hooks.get("PreToolUse") or []:
        if not isinstance(entry, dict) or "Bash" not in str(entry.get("matcher", "")):
            continue
        for hook in entry.get("hooks") or []:
            command = hook.get("command", "") if isinstance(hook, dict) else ""
            if "prism-hook" in command and "--gate protect" in command:
                hooked = True
    if missing or not hooked:
        details = []
        if missing:
            details.append("Edits do not ask for %s; add to permissions.ask in .claude/settings.json:"
                           % _plural(len(missing), "rule"))
            details.extend(_listing(missing))
        if not hooked:
            details.append("Shell commands (sed -i, echo >, tee) do not ask: no `--gate protect` hook")
            details.append("under PreToolUse `Bash` in .claude/settings.json. Add beside the push gate:")
            details.append('  sh "$CLAUDE_PROJECT_DIR/.prism/adapters/lib/prism-hook" --harness claude-code '
                           '--gate protect')
        report.failed("protected files: Claude Code will not ask before every change to them", *details)
        return
    report.passed("protected files: %s ask before an edit (Claude Code)" % _plural(count, "pattern"))
    report.warn("shell commands that compute paths are not covered",
                "The protect hook reads the words of a command: `sed -i`, `>`, `tee`, `rm`, `cp`.",
                "A script that builds the path itself (python tool.py, xargs rm, find -delete)",
                "is not seen. Review changes to protected files before you push.")


def check_commit_gate(report, root, config, name):
    """How the commit gate is reached, said only when gates.commit has steps.

    It rides the shell hook (ADR 0038): on a Tier 1 harness the agent's git
    commit runs it; elsewhere only ./prism run commit does. Where PRISM's
    deadline is shorter than a commit command's own limit (Codex: 570 s against
    600 s), a slower commit is denied as not verified rather than let through.
    """
    steps = config.gates["commit"]
    if not steps:
        return
    what = "commit gate: %s" % _plural(len(steps), "step")
    _, rows = load_manifest(root)
    row = (rows or {}).get(name) if name else None
    if not isinstance(row, dict) or not row.get("gate_active"):
        report.passed("%s, run only by hand" % what,
                      "No harness here runs it before a commit. Run ./prism run commit before committing.")
        return
    details = ["The agent's git commit runs them through the shell hook, on the files the commit will hold."]
    budget = row.get("shell_hook_timeout")
    if isinstance(budget, int) and budget - 30 < runner.DEFAULT_TIMEOUTS["commit"]:
        details.append("On %s PRISM stops at %d s: a commit whose steps take longer is denied as not verified,"
                       % (name, budget - 30))
        details.append("rather than let through by the harness's own timeout. Keep commit steps fast.")
    report.passed("%s, run before each git commit" % what, *details)


# --- the modes ------------------------------------------------------------------

def preflight(report, root, harness):
    sys.stdout.write("prism-doctor --preflight  %s  [%s]\n\n" % (root, build_stamp(root)))
    check_python(report)
    if not check_git(report, root):
        return
    config = check_config(report, root, required=False)
    if config is not None:
        check_commands(report, root, config)
        harness = harness or config.harness
    if harness:
        harness_readiness(report, root, harness)


def postflight(report, root, harness):
    sys.stdout.write("prism-doctor  %s  [%s]\n\n" % (root, build_stamp(root)))
    config = check_config(report, root, required=True)
    if config is None:
        if harness:
            check_harness(report, root, harness)
        check_yaml_editing(report)
        return
    check_commands(report, root, config)
    check_base_branch(report, root, config)
    check_harness(report, root, harness or config.harness)
    check_commit_gate(report, root, config, harness or config.harness)
    check_protected(report, root, config, harness or config.harness)
    tracked = tracked_files(root)
    found = check_modules(report, root, config, tracked)
    check_posture(report, config, found)
    check_baselines(report, root, config)
    measured = contracts.measure_all(root, config, found)
    check_proofs(report, root, config, found, measured)
    check_contracts(report, root, config, found, measured)
    check_edit_latency(report, root, config, found, tracked)
    check_yaml_editing(report)


def detect(root):
    """Which agent CLIs are on PATH. Not proof any of them will run PRISM's hooks."""
    sys.stdout.write("prism-doctor --detect  [%s]\n\n" % build_stamp(root))
    _, rows = load_manifest(root)
    if rows is None:
        sys.stderr.write("prism-doctor: no readable adapters/harnesses.json beside this script.\n")
        return 2
    for name, row in rows.items():
        cli = row.get("cli", "")
        if cli and shutil.which(cli):
            sys.stdout.write("  FOUND      %-13s (%s)  tier %s\n" % (name, cli, row.get("tier")))
        else:
            sys.stdout.write("  not found  %-13s (%s)\n" % (name, cli))
    sys.stdout.write("\nFOUND means the CLI is on PATH — not that its hooks will fire.\n"
                     "Tier 2 harnesses do not run in-turn gates at all, and nothing else\n"
                     "verifies a push for them.\n")
    return 0


USAGE = (__doc__.split("\n\n")[0] + "\n\n" + __doc__.split("\n\n")[1] + "\n").replace("doctor.py ", "prism-doctor ")


def main(argv=None):
    parser = argparse.ArgumentParser(prog="prism-doctor", add_help=False)
    parser.add_argument("--preflight", action="store_true")
    parser.add_argument("--detect", action="store_true")
    parser.add_argument("--harness")
    parser.add_argument("--root")
    parser.add_argument("--help", "-h", action="store_true")
    args, unknown = parser.parse_known_args([a for a in (argv if argv is not None else sys.argv[1:]) if a != ""])
    if unknown:
        sys.stderr.write('prism-doctor: unknown argument "%s". Use --preflight, --detect, --harness <name>, '
                         'or no argument.\n' % unknown[0])
        return 2
    if args.help:
        sys.stdout.write(USAGE)
        return 0
    root = os.path.abspath(args.root or os.getcwd())
    if args.detect:
        return detect(root)
    # Steps inherit the interpreter, as they do under the gates.
    os.environ.setdefault("PRISM_PY", sys.executable)
    report = Report()
    if args.preflight:
        preflight(report, root, args.harness)
    else:
        postflight(report, root, args.harness)
    text, status = report.verdict()
    sys.stdout.write("\n" + text)
    return status


if __name__ == "__main__":
    sys.exit(main())
