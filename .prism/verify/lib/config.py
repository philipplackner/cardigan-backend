#!/usr/bin/env python3
"""Load and validate `.prism/prism.yml`, the one file a repository configures PRISM with.

    config.py check [--file <prism.yml>]          is the file valid? one sentence per problem
    config.py show  [--file <prism.yml>] [--root <repo>]   the resolved modules and steps
    config.py get   baseBranch|harness [--root <repo>]      one resolved value, for the shell gates

THE SCHEMA IS MINIMAL ON PURPOSE (ADR 0007): every key has one stated purpose,
and `docs/handoff/CONFIG.md` states it. An unknown key is an error, never
ignored -- a misspelt `posture` that silently enforced nothing is the failure
this rules out. verify-payload keeps the key list here and the reference in
CONFIG.md identical.

Every error names the line it is on and says what to do, in one sentence:

    prism.yml:14: gates.turn[2] ("unit tests") has no `run`; every step needs the command it runs.

The gates read this file through `load()`; nothing here needs a package the
machine may not have.
"""
import argparse
import difflib
import os
import re
import sys

# LF ON STDOUT, ON EVERY PLATFORM. Every payload CLI carries this block, and
# the others point here for the reason.
#
# Windows opens stdout in text mode and translates \n to \r\n. A shell
# capturing a value with $( ) strips the \n and keeps the \r -- so `:core:domain`
# arrives as `:core:domain\r`, and the next `printf '%s:assemble'` yields
# `:core:domain\r:assemble`: a task name Gradle has never heard of, inside a
# comparison that looks correct on screen.
#
# Measured on Windows 11 ARM, where it took three rounds to find because the
# failure renders identically to a pass. stderr too: prism-hook captures it and
# emit.py puts it in a decision document.
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import yamlite  # noqa: E402

DEFAULT_PATH = os.path.join(".prism", "prism.yml")

GATES = ("edit", "turn", "commit", "push")
POSTURES = ("observe", "enforce")
NAMINGS = ("path", "colon")
# The harness ids of core/adapters/harnesses.json; verify-payload keeps the two equal.
HARNESSES = ("claude-code", "cursor", "codex", "copilot", "antigravity")

# Every key the file may hold, and nothing else. CONFIG.md documents exactly these.
TOP_KEYS = ("modules", "gates", "coverage", "posture", "baseBranch", "harness", "protect")
MODULE_KEYS = ("find", "naming", "ignore", "dependents")
STEP_KEYS = ("name", "run", "files", "fix", "baseline", "proof")
BASELINE_KEYS = ("record", "files")
PROOF_KEYS = ("file", "content", "expect", "clean")
COVERAGE_KEYS = ("report", "produce", "floors")
FLOOR_KEYS = ("default", "modules")
POSTURE_KEYS = ("default", "steps", "modules")

# `{file}`, `{module}`, `{modules}`, `{modules:<task>}` and `{path}`. Anything
# else in braces that looks like a placeholder is a typo and is refused; braces
# that do not look like one (`*.{ts,tsx}`, `${HOME}`, `{ print $1 }`) are the
# command's own and are left alone.
PLACEHOLDER = re.compile(r"(?<!\$)\{([a-z][a-z_]*)(?::([^{}\s]*))?\}")
KNOWN_PLACEHOLDERS = ("file", "module", "modules", "path")


class ConfigError(Exception):
    """The file cannot be used. `errors` holds one sentence per problem."""

    def __init__(self, errors):
        super().__init__("\n".join(errors))
        self.errors = errors


class Step:
    """One check at one gate: what runs, on which files, and how it is proven."""

    def __init__(self, gate, index, data):
        self.gate = gate
        self.index = index
        self.name = data["name"]
        self.run = data["run"]
        self.fix = data.get("fix")
        files = data.get("files")
        self.files = [files] if isinstance(files, str) else files
        self.baseline = data.get("baseline")
        self.proof = data.get("proof")
        self.mode = step_mode(self.run)

    def to_dict(self):
        out = {"name": self.name, "run": self.run, "mode": self.mode}
        for key in ("fix", "files", "baseline", "proof"):
            if getattr(self, key) is not None:
                out[key] = getattr(self, key)
        return out


class Config:
    """A validated prism.yml, with every default applied."""

    def __init__(self, data, path):
        self.path = path
        self.raw = data
        modules = data.get("modules") or {}
        self.find = modules.get("find")
        self.naming = modules.get("naming", "path")
        ignore = modules.get("ignore") or []
        self.ignore = [ignore] if isinstance(ignore, str) else list(ignore)
        self.dependents = modules.get("dependents")
        self.gates = {}
        for gate in GATES:
            steps = (data.get("gates") or {}).get(gate) or []
            self.gates[gate] = [Step(gate, i, step) for i, step in enumerate(steps)]
        coverage = data.get("coverage") or {}
        self.coverage_report = coverage.get("report")
        self.coverage_produce = coverage.get("produce")
        floors = coverage.get("floors") or {}
        self.floor_default = floors.get("default")
        self.floor_modules = dict(floors.get("modules") or {})
        posture = data.get("posture") or {}
        self.posture_default = posture.get("default", "enforce")
        self.posture_steps = dict(posture.get("steps") or {})
        self.posture_modules = {k: dict(v or {}) for k, v in (posture.get("modules") or {}).items()}
        self.base_branch = data.get("baseBranch", "main")
        self.harness = data.get("harness")
        protect = data.get("protect") or []
        protect = [protect] if isinstance(protect, str) else list(protect)
        # prism.yml itself always needs permission: it says what blocks.
        if ".prism/prism.yml" not in protect:
            protect.append(".prism/prism.yml")
        self.protect = protect

    def steps(self):
        for gate in GATES:
            for step in self.gates[gate]:
                yield step

    def step_names(self):
        return sorted({step.name for step in self.steps()})

    def posture_for(self, step_name, module_name=None):
        """observe or enforce for one step, in one module when it runs per module."""
        if module_name is not None:
            override = self.posture_modules.get(module_name, {}).get(step_name)
            if override is not None:
                return override
        return self.posture_steps.get(step_name, self.posture_default)

    def floor_for(self, module_name):
        """The coverage floor for a module, or None when coverage is not checked."""
        if module_name in self.floor_modules:
            return self.floor_modules[module_name]
        return self.floor_default


def step_mode(command):
    """How often a command runs: per `file`, per `module`, once with all `modules`, or once (`repo`)."""
    names = {match.group(1) for match in PLACEHOLDER.finditer(command or "")}
    if "file" in names:
        return "file"
    if "modules" in names:
        return "modules"
    if "module" in names or "path" in names:
        return "module"
    return "repo"


# --- validation -------------------------------------------------------------

def _where(path):
    out = ""
    for part in path:
        if isinstance(part, int):
            out += "[%d]" % part
        else:
            out += ("." if out else "") + part
    return out


class _Checker:
    def __init__(self, positions, label):
        self.positions = positions
        self.label = label
        self.errors = []

    def line(self, path):
        path = tuple(path)
        while path not in self.positions and path:
            path = path[:-1]
        return self.positions.get(path, 1)

    def err(self, path, sentence):
        self.errors.append("%s:%d: %s" % (self.label, self.line(path), sentence[:1].upper() + sentence[1:]))

    def keys(self, value, path, allowed, what):
        for key in value:
            if key not in allowed:
                guess = difflib.get_close_matches(str(key), allowed, n=1)
                hint = ("; did you mean `%s`?" % guess[0]) if guess else \
                       ("; %s may hold only %s." % (what, ", ".join("`%s`" % k for k in allowed)))
                self.err(path + (key,), "`%s` is not a key PRISM knows%s" % (_where(path + (key,)), hint))

    def mapping(self, value, path, what):
        if not isinstance(value, dict):
            self.err(path, "`%s` must be a mapping of keys (%s), not %s." % (_where(path), what, _kind(value)))
            return False
        return True

    def string(self, value, path, what, allow_empty=False):
        if not isinstance(value, str):
            self.err(path, "`%s` must be text (%s), not %s." % (_where(path), what, _kind(value)))
            return False
        if not allow_empty and not value.strip():
            self.err(path, "`%s` is empty; it must be %s." % (_where(path), what))
            return False
        return True

    def strings(self, value, path, what):
        """A string or a list of strings."""
        if isinstance(value, str):
            return self.string(value, path, what)
        if not isinstance(value, list) or not value:
            self.err(path, "`%s` must be %s, or a list of them, not %s." % (_where(path), what, _kind(value)))
            return False
        ok = True
        for i, item in enumerate(value):
            ok = self.string(item, path + (i,), what) and ok
        return ok

    def choice(self, value, path, choices):
        if value not in choices:
            self.err(path, "`%s` is %s; it must be one of %s." % (
                _where(path), _show(value), ", ".join("`%s`" % c for c in choices)))
            return False
        return True

    def percent(self, value, path):
        if isinstance(value, bool) or not isinstance(value, (int, float)) or not 0 <= value <= 100:
            self.err(path, "`%s` is %s; a coverage floor is a number from 0 to 100." % (_where(path), _show(value)))
            return False
        return True


def _kind(value):
    if value is None:
        return "empty"
    if isinstance(value, bool):
        return "true/false"
    if isinstance(value, (int, float)):
        return "a number"
    if isinstance(value, str):
        return "text"
    if isinstance(value, list):
        return "a list"
    return "a mapping"


def _show(value):
    if value is None:
        return "empty"
    if isinstance(value, str):
        return "`%s`" % value
    return _kind(value)


def _placeholders(check, command, path, gate):
    """Refuse unknown placeholders and combinations that have no meaning."""
    names = set()
    for match in PLACEHOLDER.finditer(command):
        name, task = match.group(1), match.group(2)
        if name not in KNOWN_PLACEHOLDERS:
            guess = difflib.get_close_matches(name, KNOWN_PLACEHOLDERS, n=1)
            check.err(path, "`%s` uses the placeholder `{%s}`, which PRISM does not know%s" % (
                _where(path), match.group(0)[1:-1],
                ("; did you mean `{%s}`?" % guess[0]) if guess else
                "; the placeholders are {file}, {module}, {modules}, {modules:<task>} and {path}."))
            continue
        if task is not None and name != "modules":
            check.err(path, "`%s` writes `%s`, but only {modules} takes a task (`{modules:test}`)." % (
                _where(path), match.group(0)))
            continue
        if name == "modules" and task == "":
            check.err(path, "`%s` writes `{modules:}` with no task; write `{modules:<task>}` or `{modules}`." % _where(path))
            continue
        names.add(name)
    if "file" in names and gate != "edit":
        check.err(path, "`%s` uses {file}, which exists only at the `edit` gate; at `%s` use {module}, "
                        "{modules} or no placeholder." % (_where(path), gate))
    if "file" in names and names & {"module", "modules", "path"}:
        check.err(path, "`%s` mixes {file} with a module placeholder; a command runs per file or per module, "
                        "not both." % _where(path))
    if "modules" in names and names & {"module", "path"}:
        check.err(path, "`%s` mixes {modules} (one run for all) with {module} or {path} (one run each); "
                        "pick one." % _where(path))


def _step(check, step, path, gate, names):
    if not isinstance(step, dict):
        check.err(path, "`%s` must be a step with at least `name` and `run`, not %s." % (_where(path), _kind(step)))
        return
    check.keys(step, path, STEP_KEYS, "a step")
    label = step.get("name") if isinstance(step.get("name"), str) else None
    title = "%s (\"%s\")" % (_where(path), label) if label else _where(path)
    if "name" not in step:
        check.err(path, "`%s` has no `name`; every step needs one, for messages, `status` and `posture`." % title)
    elif check.string(step["name"], path + ("name",), "the step's name"):
        if step["name"] in names:
            check.err(path + ("name",), "`%s` repeats the step name `%s` at the `%s` gate; names must be "
                                        "unique within a gate." % (title, step["name"], gate))
        names.add(step["name"])
    if "run" not in step:
        check.err(path, "`%s` has no `run`; every step needs the command it runs." % title)
    elif check.string(step["run"], path + ("run",), "a shell command"):
        _placeholders(check, step["run"], path + ("run",), gate)
    if "files" in step:
        if check.strings(step["files"], path + ("files",), "a file pattern such as \"**/*.kt\""):
            for i, pattern in enumerate([step["files"]] if isinstance(step["files"], str) else step["files"]):
                if pattern.startswith("/") or pattern.startswith("./") or "\\" in pattern:
                    check.err(path + ("files",), "`%s` pattern `%s` must be relative to the repository root, "
                                                 "with / separators and no leading ./ or /." % (_where(path + ("files",)), pattern))
    if "fix" in step:
        if gate != "edit":
            check.err(path + ("fix",), "`%s` has `fix`, which only the `edit` gate runs; move the repair "
                                       "to an `edit` step or remove it." % title)
        elif check.string(step["fix"], path + ("fix",), "a shell command"):
            _placeholders(check, step["fix"], path + ("fix",), gate)
    if "baseline" in step and check.mapping(step["baseline"], path + ("baseline",), "`record` and `files`"):
        base = step["baseline"]
        check.keys(base, path + ("baseline",), BASELINE_KEYS, "`baseline`")
        for key, what in (("record", "the command that records today's findings"),
                          ("files", "the baseline file pattern")):
            if key not in base:
                check.err(path + ("baseline",), "`%s.baseline` has no `%s`; it needs %s." % (title, key, what))
            elif key == "record":
                check.string(base[key], path + ("baseline", key), what)
            else:
                check.strings(base[key], path + ("baseline", key), what)
    if "proof" in step and check.mapping(step["proof"], path + ("proof",), "`file`, `content` and `expect`"):
        proof = step["proof"]
        check.keys(proof, path + ("proof",), PROOF_KEYS, "`proof`")
        for key, what in (("file", "the path the doctor plants"), ("content", "the bad snippet"),
                          ("expect", "the text the step's output must contain")):
            if key not in proof:
                check.err(path + ("proof",), "`%s.proof` has no `%s`; it needs %s." % (title, key, what))
            else:
                check.string(proof[key], path + ("proof", key), what)
        if "clean" in proof:
            check.string(proof["clean"], path + ("proof", "clean"), "the snippet the step passes")


def validate(data, positions, label="prism.yml"):
    """Every problem with `data`, one sentence each; an empty list means valid."""
    check = _Checker(positions, label)
    if data is None:
        check.err((), "the file is empty; it needs at least `gates` (`gates: {}` for no steps yet).")
        return check.errors
    if not isinstance(data, dict):
        check.err((), "the file must be a mapping of keys (`gates`, `modules`, ...), not %s." % _kind(data))
        return check.errors
    check.keys(data, (), TOP_KEYS, "prism.yml")

    if "modules" in data and data["modules"] is not None and check.mapping(data["modules"], ("modules",), "`find`, `naming`, `ignore`, `dependents`"):
        mods = data["modules"]
        check.keys(mods, ("modules",), MODULE_KEYS, "`modules`")
        if "find" in mods and check.string(mods["find"], ("modules", "find"), "a marker file name such as build.gradle.kts"):
            if "/" in mods["find"] or "\\" in mods["find"]:
                check.err(("modules", "find"), "`modules.find` is `%s`; it is a file name, not a path "
                                               "(every folder holding that file is a module)." % mods["find"])
        if "naming" in mods:
            check.choice(mods["naming"], ("modules", "naming"), NAMINGS)
        if "ignore" in mods:
            check.strings(mods["ignore"], ("modules", "ignore"), "a folder such as build-logic")
        if "dependents" in mods and check.string(mods["dependents"], ("modules", "dependents"), "a shell command"):
            _placeholders(check, mods["dependents"], ("modules", "dependents"), "turn")
            if step_mode(mods["dependents"]) != "modules":
                check.err(("modules", "dependents"), "`modules.dependents` must pass the changed modules to its "
                                                     "command with {modules}.")
        if "find" not in mods and set(mods) & {"naming", "ignore", "dependents"}:
            check.err(("modules",), "`modules` has no `find`, so the whole repository is one module and "
                                    "`naming`, `ignore` and `dependents` have nothing to act on; add `find`.")

    gates = data.get("gates")
    if "gates" not in data:
        check.err((), "there is no `gates` section; add steps at `edit`, `turn`, `commit` or `push`, or `gates: {}` "
                      "for no steps yet.")
    elif check.mapping(gates, ("gates",), "`edit`, `turn`, `commit`, `push`"):
        # `gates: {}` is the manual install's skeleton (ADR 0034): valid, nothing to
        # run yet. A gate named with no steps is still refused, as a typo would be.
        check.keys(gates, ("gates",), GATES, "`gates`")
        for gate in GATES:
            if gate not in gates:
                continue
            steps = gates[gate]
            path = ("gates", gate)
            if not isinstance(steps, list) or not steps:
                check.err(path, "`gates.%s` must be a list of steps (each `- name: ...` with `run: ...`), not %s; "
                                "remove the gate if it has none." % (gate, _kind(steps)))
                continue
            names = set()
            for i, step in enumerate(steps):
                _step(check, step, path + (i,), gate, names)

    step_names = set()
    if isinstance(gates, dict):
        for gate in GATES:
            for step in gates.get(gate) or [] if isinstance(gates.get(gate), list) else []:
                if isinstance(step, dict) and isinstance(step.get("name"), str):
                    step_names.add(step["name"])
    # The push gate's coverage check has a posture of its own, under this name,
    # whenever there is a coverage section to check.
    if step_names and isinstance(data.get("coverage"), dict):
        step_names.add("coverage")

    if "coverage" in data and check.mapping(data["coverage"], ("coverage",), "`report`, `produce`, `floors`"):
        cov = data["coverage"]
        check.keys(cov, ("coverage",), COVERAGE_KEYS, "`coverage`")
        if "report" in cov:
            check.string(cov["report"], ("coverage", "report"), "the coverage report path")
        else:
            check.err(("coverage",), "`coverage` has no `report`; PRISM needs to know where the report is.")
        if "produce" in cov and check.string(cov["produce"], ("coverage", "produce"), "a shell command"):
            _placeholders(check, cov["produce"], ("coverage", "produce"), "push")
        if "floors" in cov and check.mapping(cov["floors"], ("coverage", "floors"), "`default`, `modules`"):
            floors = cov["floors"]
            check.keys(floors, ("coverage", "floors"), FLOOR_KEYS, "`coverage.floors`")
            if "default" in floors:
                check.percent(floors["default"], ("coverage", "floors", "default"))
            if "modules" in floors and check.mapping(floors["modules"], ("coverage", "floors", "modules"), "module: floor"):
                for name, value in floors["modules"].items():
                    check.percent(value, ("coverage", "floors", "modules", name))

    if "posture" in data and check.mapping(data["posture"], ("posture",), "`default`, `steps`, `modules`"):
        posture = data["posture"]
        check.keys(posture, ("posture",), POSTURE_KEYS, "`posture`")
        if "default" in posture:
            check.choice(posture["default"], ("posture", "default"), POSTURES)
        if "steps" in posture and check.mapping(posture["steps"], ("posture", "steps"), "step name: observe|enforce"):
            for name, value in posture["steps"].items():
                _posture_step(check, name, value, ("posture", "steps", name), step_names)
        if "modules" in posture and check.mapping(posture["modules"], ("posture", "modules"), "module: {step: observe|enforce}"):
            for module, steps in posture["modules"].items():
                path = ("posture", "modules", module)
                if check.mapping(steps, path, "step name: observe|enforce"):
                    for name, value in steps.items():
                        _posture_step(check, name, value, path + (name,), step_names)

    if "baseBranch" in data and check.string(data["baseBranch"], ("baseBranch",), "a branch name such as main"):
        if data["baseBranch"].startswith("-") or " " in data["baseBranch"]:
            check.err(("baseBranch",), "`baseBranch` is `%s`, which is not a branch name." % data["baseBranch"])
    if "harness" in data and data["harness"] is not None:
        check.choice(data["harness"], ("harness",), HARNESSES)
    if "protect" in data:
        check.strings(data["protect"], ("protect",), "a file pattern")
    return check.errors


def _posture_step(check, name, value, path, step_names):
    if step_names and name not in step_names:
        guess = difflib.get_close_matches(str(name), sorted(step_names), n=1)
        check.err(path, "`%s` names the step `%s`, which no gate has%s" % (
            _where(path), name, ("; did you mean `%s`?" % guess[0]) if guess else "."))
    check.choice(value, path, POSTURES)


def parse(text, label="prism.yml"):
    """Validated Config from text; raises ConfigError."""
    try:
        data, positions = yamlite.load(text)
    except yamlite.YamlError as error:
        raise ConfigError(["%s:%d: %s" % (label, error.line, _sentence(error.message))])
    errors = validate(data, positions, label)
    if errors:
        raise ConfigError(errors)
    return Config(data, label)


def _sentence(message):
    message = message[:1].upper() + message[1:]
    return message if message.endswith((".", "?")) else message + "."


def load(path=None, root=None):
    """Validated Config from a file; raises ConfigError (also for a missing file)."""
    if path is None:
        path = os.path.join(root or os.getcwd(), DEFAULT_PATH)
    label = os.path.relpath(path, root) if root else path
    try:
        with open(path, encoding="utf-8") as handle:
            text = handle.read()
    except OSError as error:
        if getattr(error, "errno", None) == 2:
            raise ConfigError(["%s: there is no PRISM configuration here; PRISM reads %s." % (label, DEFAULT_PATH)])
        raise ConfigError(["%s: cannot be read (%s)." % (label, error.strerror)])
    return parse(text, label)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = parser.add_subparsers(dest="cmd", required=True)
    for name in ("check", "show", "get"):
        cmd = sub.add_parser(name)
        cmd.add_argument("--file")
        cmd.add_argument("--root")
        if name == "get":
            cmd.add_argument("key", choices=("baseBranch", "harness"))
    args = parser.parse_args(argv)
    root = args.root or os.getcwd()
    try:
        config = load(args.file, root if not args.file else None)
    except ConfigError as error:
        for line in error.errors:
            sys.stderr.write(line + "\n")
        sys.stderr.write("%d problem%s; nothing was run.\n" % (len(error.errors), "" if len(error.errors) == 1 else "s"))
        return 1
    if args.cmd == "get":
        # A resolved value for the shell: the default applied, nothing for unset.
        value = config.base_branch if args.key == "baseBranch" else config.harness
        if value is not None:
            print(value)
        return 0
    if args.cmd == "check":
        counts = ", ".join("%d at %s" % (len(config.gates[g]), g) for g in GATES if config.gates[g])
        print("%s is valid: %s." % (config.path, counts))
        return 0
    import modules as modules_lib
    try:
        found = modules_lib.discover(root, config)
    except modules_lib.ModuleError as error:
        sys.stderr.write("%s\n" % error)
        return 1
    print("modules (%s):" % ("found by %s" % config.find if config.find else "the whole repository"))
    for module in found.modules:
        print("  %s  %s" % (module.name, module.path))
    for gate in GATES:
        if not config.gates[gate]:
            continue
        print("%s:" % gate)
        for step in config.gates[gate]:
            files = (" files " + ", ".join(step.files)) if step.files else ""
            print("  %s  [%s, %s]%s" % (step.name, step.mode, config.posture_for(step.name), files))
            print("    run: %s" % step.run)
            if step.fix:
                print("    fix: %s" % step.fix)
    return 0


if __name__ == "__main__":
    sys.exit(main())
