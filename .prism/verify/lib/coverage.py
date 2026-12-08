#!/usr/bin/env python3
"""Coverage for any stack: find a module's report, read it, record it, judge it.

    coverage.py produce [--root <repo>] [--raise] [<module>...]   run `coverage.produce`, record each module,
                                                        and with --raise, raise the floors (below)
    coverage.py raise   [--root <repo>] [<module>...]   raise module floors to their current measurement
    coverage.py record  [--root <repo>] --module <m>     record the report as it stands, if it is current
    coverage.py verdict [--root <repo>] --module <m>     one word and its numbers (below)
    coverage.py table   [--root <repo>] [<module>...]    MODULE STATE COVERAGE FLOOR; read-only

prism.yml says where and how (ADR 0009):

    coverage:
      report: "{path}/build/reports/kover/report.xml"   # {path}: the module's folder; {module}: its name
      produce: ./gradlew {module}:koverXmlReport        # what ./prism coverage runs
      floors: {default: 80, modules: {":core:crypto": 100}}

THREE FORMATS, DETECTED BY CONTENT, never by file name: JaCoCo XML (Kover
writes the same), Cobertura XML, and lcov. A report named `report.xml` can be
either XML shape, and lcov has no fixed name at all.

CHECK A RESULT, NEVER PRODUCE ONE. The push gate reads a recorded measurement
and the report it came from; it never runs a test suite. A gate that produced
coverage would spend an hour inside a hook, and a hook that times out is a
push nobody verified. So `./prism coverage` (produce) does the slow part, and
`record` writes down which code the number belongs to:

    <state>/coverage/<module>.json = {module, fingerprint, report,
                                      report_sha256, percent, recorded_at}

<state> is $PRISM_STATE_DIR, else <root>/.prism/verify/state.

THE FINGERPRINT IS CONTENT, NOT TIME. It is git's tree id of the module's folder
in the working tree as it stands (gate.working_tree), so a checkout, a stash
pop or a no-op save that moves an mtime and no byte leaves a measurement
current, and any changed byte under the module makes it `stale`. 0.8.1 began
with mtimes and spent three releases rescuing measurements from them. For the
root module, PRISM's own folder (`.prism/`) is left out: raising a floor is not
a change to the code the number measured.

IT CAN ONLY RECORD WHAT IS ALREADY TRUE. `record` refuses a report older than
the code beside it, and `produce` refuses one its command did not write. A
command that could stamp an old report as current would be a way to declare
any number acceptable, and the most attractive escape hatch in the framework.
Times are used only to REFUSE; acceptance is always the fingerprint.

VERDICT WORDS, one line, `verdict` exits 0 for the first three and 1 for the rest:

    pass <pct> <floor>     measured, current, at or above the floor
    not-checked            no floor, or a floor of 0: nothing to measure
    observe <word> ...     posture `coverage: observe`; reported, never blocks
    low <pct> <floor>      measured, current, below the floor
    no-report              the report file is not there
    unreadable <why>       there is a file, but not one of the three formats
    no-line-data           a report with no lines in it
    no-record              a report nobody recorded (run ./prism coverage)
    stale                  the module or its report changed since it was recorded

RAISE ONLY EVER RAISES. `raise` reads each module's CURRENT record (the
fingerprint and the report must still match) and, where the module's OWN floor
(`floors.modules`) is below it, moves that floor up to the whole number under
the measurement -- never above `default`, and at `default` the entry is
removed, because a module at the default needs no line of its own. A module
with no own floor follows the default and is left alone; a floor is never
lowered. This is the ratchet the install's starting floors were seeded for: a
module that improves keeps the ground it gained. A module exempted with a
floor of 0 is not produced by default; name it to measure and raise it.

A FLOOR is normalised to one decimal, always downward (`normalise_floor`); a
percent is shown to one decimal, also downward, and compared exactly.

EXIT STATUS for the other subcommands: 0 ok, 1 error (one sentence on stderr),
2 usage (an unknown module, a bad argument).
"""
import argparse
import datetime
import fractions
import hashlib
import json
import math
import os
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import config as config_lib  # noqa: E402
import gate as gate_lib  # noqa: E402
import modules as modules_lib  # noqa: E402
import runner  # noqa: E402

# Words that do not block a push.
OK_WORDS = ("pass", "not-checked", "observe")


class CoverageError(Exception):
    """Something PRISM cannot answer: a bad config, an unknown module, git failing."""

    def __init__(self, message, status=1):
        super().__init__(message)
        self.status = status


# --- floors -----------------------------------------------------------------

def normalise_floor(value):
    """A floor to one decimal place, always DOWNWARD; an integral value stays an int.

    A floor is a decision and a measurement is not. The documented way to set
    a starting floor is "a number you have already measured", and a
    measurement looks like 98.30508474576271 -- so that is what gets pasted in.
    It then reads as a decision made to a ten-billionth of a percent, and it
    breaks every column that prints it. Flooring can only make the requirement
    weaker by less than 0.1pp; rounding UP would deny the very push that
    measured the number. (0.8.1's `_normalise_threshold`, unchanged.)
    """
    if value is None or isinstance(value, bool) or not isinstance(value, (int, float)):
        return value
    if isinstance(value, int):
        return value
    if float(value).is_integer():
        return int(value)
    return math.floor(value * 10) / 10.0


def floor_for(config, module):
    """The module's floor, normalised; None when coverage is not checked for it."""
    return normalise_floor(config.floor_for(module.name))


def has_floors(config):
    return config.floor_default is not None or bool(config.floor_modules)


def checked(config, module):
    """False for no floor and for a floor of 0, the way to exempt a module nothing can measure."""
    floor = floor_for(config, module)
    return floor is not None and floor != 0


# --- the report ---------------------------------------------------------------

def report_path(config, module):
    """The module's report, relative to the root, `/`-separated; None when coverage is not configured.

    `{path}` is the module's folder and `{module}` its name. With neither, the
    one report covers the whole repository. `./x` and `a/../b` are normalised so
    the root module's `{path}/x` is plain `x`.
    """
    if not config.coverage_report:
        return None
    text = config.coverage_report.replace("{path}", module.path).replace("{module}", module.name)
    return os.path.normpath(text).replace(os.sep, "/")


class Measurement:
    """(covered, total) lines, or only a percent when the report gives nothing else."""

    def __init__(self, fmt, covered=None, total=None, rate=None):
        self.fmt = fmt
        self.covered = covered
        self.total = total
        self.rate = rate  # Cobertura's line-rate, 0..1, when it has no line counts

    @property
    def empty(self):
        return self.rate is None and not self.total

    def exact(self):
        """The percent as an exact fraction, so 79.99... is never compared as 80."""
        if self.rate is not None:
            return fractions.Fraction(str(self.rate)) * 100
        return fractions.Fraction(self.covered * 100, self.total)

    def percent(self):
        """One decimal, downward: shown and recorded; never what is compared."""
        return math.floor(self.exact() * 10) / 10.0


class Unreadable(Exception):
    """A report that is there but cannot be read as any of the three formats."""


def _xml(text):
    try:
        root = ET.fromstring(text)
    except ET.ParseError as error:
        raise Unreadable("not well-formed XML (%s)" % error)
    if root.tag == "report":
        # JaCoCo: the report's own LINE counter is the module total; the ones
        # under <package> and <class> are parts of it.
        for counter in root.findall("counter"):
            if counter.get("type") == "LINE":
                try:
                    covered = int(counter.get("covered", "0"))
                    missed = int(counter.get("missed", "0"))
                except ValueError:
                    raise Unreadable("a JaCoCo LINE counter that is not a number")
                return Measurement("jacoco", covered, covered + missed)
        return Measurement("jacoco", 0, 0)
    if root.tag == "coverage":
        valid, covered = root.get("lines-valid"), root.get("lines-covered")
        try:
            if valid is not None and covered is not None:
                return Measurement("cobertura", int(covered), int(valid))
            if root.get("line-rate") is not None:
                return Measurement("cobertura", rate=float(root.get("line-rate")))
        except ValueError:
            raise Unreadable("Cobertura line counts that are not numbers")
        raise Unreadable("a Cobertura report with neither lines-valid/lines-covered nor line-rate")
    raise Unreadable("XML whose root is <%s>, neither JaCoCo's <report> nor Cobertura's <coverage>" % root.tag)


def _lcov(text):
    found, hit, records = 0, 0, False
    for line in text.splitlines():
        line = line.strip()
        try:
            if line.startswith("LF:"):
                found += int(line[3:])
                records = True
            elif line.startswith("LH:"):
                hit += int(line[3:])
                records = True
            elif line.startswith("SF:") or line == "end_of_record":
                records = True
        except ValueError:
            raise Unreadable("an lcov LF/LH line that is not a number: %s" % line)
    if not records:
        raise Unreadable("not a JaCoCo, Cobertura or lcov report")
    return Measurement("lcov", hit, found)


def measure(path):
    """Measurement for a report file. Raises OSError (absent) or Unreadable."""
    with open(path, "rb") as handle:
        data = handle.read()
    text = data.decode("utf-8", "replace").lstrip("﻿")
    if text.lstrip().startswith("<"):
        return _xml(text.encode("utf-8"))
    return _lcov(text)


def _sha256(path):
    with open(path, "rb") as handle:
        return hashlib.sha256(handle.read()).hexdigest()


# --- the fingerprint ------------------------------------------------------------

def tree(root):
    """The working tree's id, once per run; every module's fingerprint is read out of it."""
    try:
        return gate_lib.working_tree(root)
    except gate_lib.CannotVerify as error:
        raise CoverageError(str(error))


def fingerprint(root, module, tree_id=None):
    """git's tree id of the module's folder as it stands now. Content-exact; no mtimes.

    The root module is the whole tree less `.prism/`: PRISM's own files, its
    state and prism.yml, are not the code the number measured, and raising a
    floor must not make a measurement stale.
    """
    tree_id = tree_id or tree(root)
    if module.path == ".":
        status, out, error = gate_lib._git(root, "ls-tree", tree_id)
        if status != 0:
            raise CoverageError("prism: git could not read the working tree: %s" % error.strip())
        kept = [line for line in out.splitlines() if line.split("\t", 1)[-1] != ".prism"]
        return "root-" + hashlib.sha256("\n".join(kept).encode("utf-8")).hexdigest()[:40]
    status, out, _ = gate_lib._git(root, "rev-parse", "%s:%s" % (tree_id, module.path))
    # A folder git sees nothing in has no tree; that is a fingerprint of its own.
    return out.strip() if status == 0 and out.strip() else "empty"


# --- the record -------------------------------------------------------------------

def state_dir(root):
    return os.environ.get("PRISM_STATE_DIR") or os.path.join(root, ".prism", "verify", "state")


def safe_name(name):
    """`:core:domain` and `core/domain` -> `core_domain`; the root -> `root`."""
    out = "".join(ch if ch.isalnum() or ch in "._-" else "_" for ch in name.strip(":/."))
    return out or "root"


def record_path(root, module):
    return os.path.join(state_dir(root), "coverage", safe_name(module.name) + ".json")


def read_record(root, module):
    """The module's record, or None. One that cannot be read is no record at all."""
    try:
        with open(record_path(root, module), encoding="utf-8") as handle:
            data = json.load(handle)
    except (OSError, ValueError):
        return None
    if not isinstance(data, dict) or data.get("module") != module.name:
        return None  # two names that sanitise alike: never read another module's number
    return data


def _write_json(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    handle, scratch = tempfile.mkstemp(prefix=".coverage-", dir=os.path.dirname(path))
    try:
        with os.fdopen(handle, "w", encoding="utf-8", newline="\n") as out:
            json.dump(data, out, indent=2, sort_keys=True)
            out.write("\n")
        os.replace(scratch, path)
    except BaseException:
        try:
            os.remove(scratch)
        except OSError:
            pass
        raise


def _module_files(root, module, skip):
    """Files git sees under the module (tracked, and untracked but not ignored)."""
    args = ["ls-files", "-z", "--cached", "--others", "--exclude-standard"]
    if module.path != ".":
        args += ["--", module.path]
    status, out, _ = gate_lib._git(root, *args)
    if status != 0:
        return []
    paths = [p for p in out.split("\0") if p and p != skip]
    if module.path == ".":
        paths = [p for p in paths if not p.startswith(".prism/")]
    return paths


def _newer_than(root, module, report, stamp):
    """A file under the module changed after `stamp` (the report's mtime), or None."""
    for path in _module_files(root, module, report):
        try:
            if os.path.getmtime(os.path.join(root, path)) > stamp:
                return path
        except OSError:
            continue  # tracked but deleted: nothing newer there
    return None


def record(root, config, module, written_after=None, tree_id=None):
    """(ok, line). Writes the record only for a current, readable report.

    `written_after` is when `produce` started: a report older than that was
    not written by it, whatever the command's exit status said. Without it,
    a report older than any file beside it is refused instead.
    """
    rel = report_path(config, module)
    if rel is None:
        return False, "no-report (prism.yml has no coverage.report)"
    full = os.path.join(root, rel)
    try:
        stamp = os.path.getmtime(full)
        found = measure(full)
    except OSError:
        return False, "no-report %s" % rel
    except Unreadable as error:
        return False, "unreadable %s: %s" % (rel, error)
    if found.empty:
        return False, "no-line-data %s" % rel
    if written_after is not None:
        # Compared with the start rounded DOWN to the second, because some
        # filesystems keep whole seconds and round a fresh report's time down.
        # A report that predates the run's own second is never this run's.
        # (Was `int(start) - 1`, up to two seconds of slack: the smoke lane
        # measured an untouched report from just before a run being accepted.)
        if stamp < math.floor(written_after):
            return False, ("not-written %s: the produce command did not write it; it is older than this run"
                           % rel)
    else:
        newer = _newer_than(root, module, rel, stamp)
        if newer:
            return False, ("stale %s changed after %s was written; run ./prism coverage %s"
                           % (newer, rel, module.name))
    data = {
        "module": module.name,
        "fingerprint": fingerprint(root, module, tree_id),
        "report": rel,
        "report_sha256": _sha256(full),
        "percent": found.percent(),
        "recorded_at": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    }
    try:
        _write_json(record_path(root, module), data)
    except OSError as error:
        return False, "unwritable %s (%s)" % (record_path(root, module), error.strerror)
    return True, "recorded %s %.1f" % (modules_lib.spoken(module.name), found.percent())


# --- the verdict -------------------------------------------------------------------

class Verdict:
    def __init__(self, module, word, detail="", percent=None, floor=None, observed=False):
        self.module = module
        self.word = word
        self.detail = detail
        self.percent = percent
        self.floor = floor
        self.observed = observed

    @property
    def ok(self):
        return self.word in OK_WORDS

    def line(self):
        """What `verdict` prints: `pass 81.2 80`, `stale`, `observe low 41.0 80`, ..."""
        core = self.word if self.word != "observe" else "observe " + self.detail
        if self.word in ("pass", "low"):
            core = "%s %.1f %s" % (self.word, self.percent, _show(self.floor))
        elif self.detail and self.word != "observe":
            core = "%s %s" % (self.word, self.detail)
        return core


def _show(value):
    return "-" if value is None else str(value)


def _measured(root, config, module, tree_id):
    """Verdict before posture: one of the blocking words, or pass."""
    floor = floor_for(config, module)
    rel = report_path(config, module)
    full = os.path.join(root, rel)
    if not os.path.isfile(full):
        return Verdict(module, "no-report", floor=floor)
    try:
        found = measure(full)
    except OSError as error:
        return Verdict(module, "unreadable", error.strerror or str(error), floor=floor)
    except Unreadable as error:
        return Verdict(module, "unreadable", str(error), floor=floor)
    if found.empty:
        return Verdict(module, "no-line-data", floor=floor)
    saved = read_record(root, module)
    if saved is None:
        return Verdict(module, "no-record", percent=found.percent(), floor=floor)
    # Never rescued: a moved module, a rewritten report, or a report path
    # prism.yml no longer names all mean the number is not about this code.
    if (saved.get("fingerprint") != fingerprint(root, module, tree_id)
            or saved.get("report") != rel or saved.get("report_sha256") != _sha256(full)):
        return Verdict(module, "stale", percent=found.percent(), floor=floor)
    word = "pass" if found.exact() >= fractions.Fraction(str(floor)) else "low"
    return Verdict(module, word, percent=found.percent(), floor=floor)


def verdict(root, config, module, tree_id=None):
    """The module's Verdict. Raises CoverageError only when git cannot be read."""
    if not checked(config, module):
        return Verdict(module, "not-checked", floor=floor_for(config, module))
    measured = _measured(root, config, module, tree_id)
    # OBSERVE SHORT-CIRCUITS THE WHOLE VERDICT, not just the comparison: a
    # module nobody has promoted has no obligation to have a report at all.
    # It still says what it found, so the gap somebody is closing is visible.
    if config.posture_for("coverage", module.name) == "observe":
        return Verdict(module, "observe", measured.line(), measured.percent, measured.floor, observed=True)
    return measured


# --- produce -------------------------------------------------------------------------

def produce(root, config, chosen, out=sys.stdout):
    """Run `coverage.produce` for `chosen`, then record each. (ok, lines)."""
    if not config.coverage_produce:
        raise CoverageError("prism: prism.yml has no `coverage.produce`, so there is no command that makes "
                            "the report. Add one, or make the report yourself and run `record`.")
    command = config.coverage_produce
    mode = config_lib.step_mode(command)
    if mode == "module":
        lines = [runner.expand(command, module=m) for m in chosen]
    elif mode == "modules":
        lines = [runner.expand(command, modules=chosen)]
    else:
        lines = [command]
    env = dict(os.environ, PRISM_ROOT=root, PRISM_GATE="coverage", PRISM_STEP="coverage")
    # As baseline.py's record: a recipe's produce names "$PRISM_PY", and the
    # installer's on-ramp calls this from a process that has none exported.
    env.setdefault("PRISM_PY", sys.executable)
    started = time.time()
    for line in lines:
        out.write("prism: %s\n" % line)
        out.flush()
        result = runner.run_shell(line, root, timeout=runner.DEFAULT_TIMEOUTS["push"], env=env)
        if result.status != 0:
            tail = "\n".join(result.output.rstrip("\n").splitlines()[-40:])
            raise CoverageError("prism: the coverage command failed (exit %s), so nothing was recorded:\n  %s\n%s"
                                % (result.status, line, tail))
    tree_id = tree(root)
    ok = True
    report = []
    for module in chosen:
        recorded, text = record(root, config, module, written_after=started, tree_id=tree_id)
        ok = ok and recorded
        report.append(text if recorded else "%s: %s" % (modules_lib.spoken(module.name), text))
    return ok, report


# --- raise -------------------------------------------------------------------------

def raise_floors(root, config, chosen, tree_id=None):
    """[(module, old, new)] for each own floor raised; new None means removed (back to default).

    Only a CURRENT record counts: a stale number is not a measurement of this
    code, and raising to it would make the floor a claim nothing measured.
    Writes through yamledit, which may change `coverage.floors` and nothing else.
    """
    import yamledit
    tree_id = tree_id or tree(root)
    path = os.path.join(root, config_lib.DEFAULT_PATH)
    changes = []
    for module in chosen:
        own = config.floor_modules.get(module.name)
        if own is None:
            continue
        rel = report_path(config, module)
        saved = read_record(root, module)
        if saved is None or not os.path.isfile(os.path.join(root, rel)):
            continue
        if (saved.get("fingerprint") != fingerprint(root, module, tree_id) or saved.get("report") != rel
                or saved.get("report_sha256") != _sha256(os.path.join(root, rel))):
            continue
        target = int(math.floor(saved["percent"]))
        default = config.floor_default
        if default is not None and target >= default:
            yamledit.edit_file(path, ["coverage", "floors", "modules", module.name], delete=True)
            changes.append((module.name, own, None))
        elif target > own:
            yamledit.edit_file(path, ["coverage", "floors", "modules", module.name], target)
            changes.append((module.name, own, target))
    return changes


def raise_lines(changes, default):
    if not changes:
        return ["prism: no floor to raise; every measured module is at or below its own floor."]
    lines = []
    for name, old, new in changes:
        if new is None:
            lines.append("raised %s: %s -> the default %s (its own floor is removed)"
                         % (modules_lib.spoken(name), old, default))
        else:
            lines.append("raised %s: %s -> %s" % (modules_lib.spoken(name), old, new))
    return lines


# --- the table -----------------------------------------------------------------------

def table(root, config, chosen):
    """Lines of the read-only table. Never records, never runs a command."""
    tree_id = tree(root)
    rows = [("MODULE", "STATE", "COVERAGE", "FLOOR")]
    fix, exempt = [], []
    for module in chosen:
        v = verdict(root, config, module, tree_id)
        state = v.word if not v.observed else "observe (%s)" % v.detail.split(" ", 1)[0]
        pct = "-" if v.percent is None else "%.1f" % v.percent
        rows.append((module.name, state, pct, _show(v.floor)))
        inner = v.detail.split(" ", 1)[0] if v.observed else v.word
        if inner in ("no-report", "no-record", "stale", "no-line-data", "unreadable"):
            fix.append(module.name)
        elif v.word == "not-checked" and floor_for(config, module) == 0:
            exempt.append(module.name)
    width = max(len(r[0]) for r in rows) + 2
    lines = ["%-*s %-22s %8s %6s" % (width, *r) for r in rows]
    if fix:
        lines.append("")
        lines.append("No current result for %s. Run: ./prism coverage %s"
                     % (", ".join(modules_lib.spoken(n) for n in fix), " ".join(fix)))
    for name in exempt:
        # Contract V3: an exempt module is named with the way back in.
        lines.append("")
        lines.append("Not checked (floor 0): %s. Measure it with ./prism coverage %s, then lift its floor with "
                     "./prism coverage --raise %s" % (name, name, name))
    return lines


# --- CLI ------------------------------------------------------------------------------

def _load(root):
    try:
        config = config_lib.load(root=root)
        found = modules_lib.discover(root, config)
    except config_lib.ConfigError as error:
        raise CoverageError("\n".join(error.errors))
    except modules_lib.ModuleError as error:
        raise CoverageError(str(error))
    if not config.coverage_report:
        raise CoverageError("prism: prism.yml has no `coverage` section, so coverage is not checked here.")
    return config, found


def _modules(found, names):
    out = []
    for name in names:
        module = found.named(name)
        if module is None:
            raise CoverageError("prism: %s is not a module here; `./prism status` lists them." % name, status=2)
        out.append(module)
    return out


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = parser.add_subparsers(dest="cmd", required=True)
    for name in ("produce", "table", "raise"):
        cmd = sub.add_parser(name)
        cmd.add_argument("--root", default=os.getcwd())
        cmd.add_argument("modules", nargs="*")
        if name == "produce":
            cmd.add_argument("--raise", dest="raise_floors", action="store_true",
                             help="after recording, raise each module's own floor to its measurement")
    for name in ("record", "verdict"):
        cmd = sub.add_parser(name)
        cmd.add_argument("--root", default=os.getcwd())
        cmd.add_argument("--module", required=True)
    args = parser.parse_args(argv)
    root = os.path.abspath(args.root)
    try:
        config, found = _load(root)
        if args.cmd == "verdict":
            v = verdict(root, config, _modules(found, [args.module])[0])
            print(v.line())
            return 0 if v.ok else 1
        if args.cmd == "record":
            recorded, text = record(root, config, _modules(found, [args.module])[0])
            print(text)
            return 0 if recorded else 1
        if args.cmd == "table":
            chosen = _modules(found, args.modules) if args.modules else found.modules
            for line in table(root, config, chosen):
                print(line)
            return 0
        if args.cmd == "raise":
            chosen = _modules(found, args.modules) if args.modules else found.modules
            for line in raise_lines(raise_floors(root, config, chosen), config.floor_default):
                print(line)
            return 0
        # produce: by default every module coverage is not switched off for
        # (a floor of 0). No floors at all still measures: that is how the
        # installer finds the numbers to seed them with.
        chosen = (_modules(found, args.modules) if args.modules
                  else [m for m in found.modules if floor_for(config, m) != 0])
        if not chosen and not found.modules:
            print("prism: no modules; nothing to measure.")
            return 0
        if not chosen:
            names = [m.name for m in found.modules]
            print("prism: every module has a floor of 0, which exempts it from coverage: %s.\n"
                  "  Name one to measure it anyway; --raise also lifts its floor (at most to the default):\n"
                  "    ./prism coverage --raise %s" % (", ".join(names), names[0]))
            return 0
        ok, lines = produce(root, config, chosen)
        for line in lines:
            print(line)
        if args.raise_floors:
            # Raised from whatever was recorded, even when another module's
            # report was refused: raise reads only current records anyway.
            for line in raise_lines(raise_floors(root, config, chosen), config.floor_default):
                print(line)
        return 0 if ok else 1
    except CoverageError as error:
        sys.stderr.write("%s\n" % error)
        return error.status


if __name__ == "__main__":
    sys.exit(main())
