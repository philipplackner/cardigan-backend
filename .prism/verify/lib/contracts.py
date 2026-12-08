#!/usr/bin/env python3
"""PRISM's contracts, measured in the repository with its own commands.

docs/handoff/CONTRACTS.md (shipped as .prism/CONTRACTS.md) is the catalogue,
ADR 0031 the decision. PRISM does not know how a tool behaves; it knows what a
step, a fix, a baseline and a coverage measurement must do to be trusted, and
measures that here. This module names no tool, and must not: a tool's quirk
shows up as a contract it fails, in that repository.

ONE PLANT, SEVERAL RUNS, IN AN ORDER THAT MEASURES HONESTLY AND LEAVES NOTHING.
For a step with a `proof`, at its path:

    r0   the step on the files as they are              (S2's reference, B1)
    r1   the bad sample planted                          (D5, S1, S4, B1)
    r1b  the same, again                                 (S1; F1 compares the file)
    r2   the bad sample removed                          (S2)
    r3   the bad sample in a folder git ignores          (S3)
    r6   the bad sample in every other module at once    (S6)
    r4   the good sample (`proof.clean`) planted         (S4, S5)
    r5   a file the baseline names, one empty line added (B2), then restored

r4 is last at the proof's path, so a tool that remembers each file's last
result remembers a passing one: the doctor leaves no stale result behind, and
S2 has already measured whether the tool would have. An `edit` step runs only
on the file written, so r0, r2, r3 and r5 do not apply to it.

THE VERDICT DEPENDS ON WHERE THE TOOL CAME FROM. `.prism/contracts.json`
records each step's `origin`: `added` (PRISM put the tool in, so it must have
been qualified) or `existing` (the project's own). A blocking contract failed
by an added step fails the doctor; by an existing one it is a caveat, warned
and named when the step fails at a gate. An unrecorded origin is `existing`:
PRISM never blocks a tool it cannot show it added.
"""
import contextlib
import json
import os
import signal
import subprocess
import sys

# LF on stdout and stderr whatever the platform -- see lib/config.py for why.
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import runner  # noqa: E402

#: id -> (title, the contract in one sentence, severity). CONTRACTS.md says why.
CONTRACTS = {
    "S1": ("deterministic", "the same files give the same verdict, run after run", "block"),
    "S2": ("current", "the result depends only on the files as they are now; a removed file is not reported",
           "block"),
    "S3": ("owned files only", "nothing is reported or baselined in files git ignores", "block"),
    "S4": ("proven both ways", "the bad sample is reported, and the good sample passes", "block"),
    "S6": ("every module", "a bad sample planted in each module is reported there", "warn"),
    "S5": ("gates agree", "steps of the same name at different gates give the same verdict on the proof's samples",
           "warn"),
    "F1": ("idempotent fix", "a second fix over its own output changes nothing", "warn"),
    "B1": ("old quiet, new loud", "with the baseline recorded the step passes, and a new finding still fails it",
           "block"),
    "B2": ("survives an unrelated edit",
           "a file the baseline names still passes after an empty line is added at its top", "warn"),
    "V1": ("deterministic coverage", "the coverage command gives the same percentage twice", "warn"),
    "V2": ("measurable where tested", "a module the steps pass on can be measured", "warn"),
    "V3": ("no silent exemption", "a module with a floor of 0 is named wherever coverage is checked", "warn"),
}
#: What the human is told when a tool they may choose breaks a contract: what
#: the tool does, in plain words, with no id and no PRISM term (owner, 2026-10-24).
DOWNSIDE = {
    "S1": "it can give a different answer on the same code from one run to the next",
    "S2": "it can keep reporting a file after the file was deleted",
    "S3": "it also checks files git ignores, such as generated code",
    "S4": "it can fail on code that has nothing wrong with it",
    "S6": "it does not check every module",
    "S5": "it can disagree with itself between the check after an edit and the check at the end of a turn",
    "F1": "its automatic fix can keep changing a file it has already fixed",
    "B1": "once today's findings are recorded, it can stay quiet about new ones too",
    "B2": "old findings in a file can come back when lines above them move",
    "V1": "its coverage number can change between two runs on the same code",
    "V2": "it cannot measure coverage in some modules whose tests pass",
    "V3": "some modules are not checked for coverage at all",
}
#: The contracts measured on each proven step, in the order they are reported.
STEP_CONTRACTS = ("S1", "S2", "S3", "S4", "S6", "F1", "B1", "B2")
STATE = os.path.join(".prism", "contracts.json")

PASS, FAIL, SKIP = "pass", "fail", "skip"


# --- planting (shared with the doctor's D5 and D14) -------------------------

class _OneStep:
    """Just enough of a Config for runner.plan to plan one step, enforcing."""

    def __init__(self, step):
        self.gates = {step.gate: [step]}

    @staticmethod
    def posture_for(*_):
        return "enforce"


class _EveryInvocation(_OneStep):
    """Observing, so a plan runs for every module even after one fails (S6 reads each module's output)."""

    @staticmethod
    def posture_for(*_):
        return "observe"


def plan_step(step, path, found):
    """The invocations `step`'s gate would run if `path` had changed: same placeholders,
    same owning module, same widening for a file in no submodule. Never dependents:
    those widen to modules the file is not in."""
    return runner.plan(_OneStep(step), step.gate, [path], found, widen=step.gate != "edit",
                       ignore_posture=True)


@contextlib.contextmanager
def cleanup_on_signal():
    """Turn SIGTERM/SIGHUP into SystemExit, so a planted file's `finally` runs."""
    def handler(signum, _frame):
        raise SystemExit(128 + signum)
    previous = {}
    for name in ("SIGTERM", "SIGHUP"):
        number = getattr(signal, name, None)
        if number is None:
            continue
        try:
            previous[number] = signal.signal(number, handler)
        except (ValueError, OSError):
            pass  # not the main thread; KeyboardInterrupt still unwinds through finally
    try:
        yield
    finally:
        for number, old in previous.items():
            signal.signal(number, old)


def plant(root, relative, content):
    """Write a sample; (full path, folders created). Refuses to replace anything."""
    full = os.path.join(root, relative)
    missing = []
    folder = os.path.dirname(full)
    while not os.path.isdir(folder):
        missing.append(folder)
        folder = os.path.dirname(folder)
    created = []
    try:
        for folder in reversed(missing):
            os.mkdir(folder)
            created.append(folder)
        with open(full, "x", encoding="utf-8", newline="") as handle:
            handle.write(content if content.endswith("\n") else content + "\n")
    except BaseException:
        unplant(full, created)
        raise
    return full, created


def unplant(full, created):
    try:
        os.remove(full)
    except FileNotFoundError:
        pass
    for folder in reversed(created):
        try:
            os.rmdir(folder)
        except OSError:
            pass  # the tool wrote something there; it is the tool's, not ours to delete


def inside(root, relative):
    if os.path.isabs(relative) or relative.startswith(("/", "\\")):
        return False
    full = os.path.normpath(os.path.join(root, relative))
    return full == os.path.normpath(root) or full.startswith(os.path.normpath(root) + os.sep)


# --- the record -----------------------------------------------------------

def load(root):
    try:
        with open(os.path.join(root, STATE), encoding="utf-8") as handle:
            data = json.load(handle)
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def save(root, data):
    path = os.path.join(root, STATE)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as handle:
        json.dump(data, handle, indent=2, sort_keys=True)
        handle.write("\n")


def origin_of(record, label):
    return (record.get("steps", {}).get(label) or {}).get("origin", "existing")


def caveats(root, gate, name):
    """Lines naming the step's failed contracts, for a gate's failure message."""
    steps = load(root).get("steps", {})
    entry = steps.get("%s/%s" % (gate, name))
    if entry is None:
        entry = next((v for k, v in sorted(steps.items()) if k.split("/", 1)[-1] == name), None)
    lines = []
    for cid in STEP_CONTRACTS:
        measured = ((entry or {}).get("contracts") or {}).get(cid) or {}
        if measured.get("verdict") == FAIL:
            title, sentence, _ = CONTRACTS[cid]
            detail = (measured.get("detail") or [""])[0]
            lines.append("caveat %s (%s): %s.%s" % (cid, title, sentence, " Measured: %s" % detail if detail else ""))
    return lines


# --- measuring one step ----------------------------------------------------

class Measure:
    """Everything one step's runs showed: D5 reads `problem` and `planted`; D18 the verdicts."""

    def __init__(self, step):
        self.step = step
        self.label = "%s/%s" % (step.gate, step.name)
        self.problem = None     # (kind, detail) when the proof cannot be planted or never runs
        self.plan = None
        self.planted = None     # r1's Outcome
        self.caught = False     # r1 reported `expect`
        self.good = None        # r4 passed the good sample: True, False, or None (no `clean`)
        self.verdicts = {}      # id -> (verdict, [detail lines])
        self.unreached = []     # S6: the modules a bad sample planted in passed


def _out(outcome):
    return "\n".join(result.output for _, result in outcome.results) if outcome else ""


def _count(outcome, expect):
    return _out(outcome).count(expect) if outcome is not None else 0


def _names(outcome, expect, rel):
    """The step reported `expect` on a line that names `rel`: that file, not another one's stale result."""
    return any(expect in line and rel in line.replace("\\", "/") for line in _out(outcome).splitlines())


def _caught(outcome, expect, before=0):
    """The step failed and reported `expect` more often than before anything was planted."""
    return outcome is not None and outcome.failed is not None and _count(outcome, expect) > before


def _read(full):
    try:
        with open(full, "rb") as handle:
            return handle.read()
    except OSError:
        return None


def _ignored_folder(root, near):
    """A folder git ignores inside `near` (a module's folder, '' for the root), already there."""
    args = ["git", "-C", root, "ls-files", "--others", "--ignored", "--exclude-standard", "--directory"]
    if near:
        args += ["--", near]
    out = subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, check=False)
    folders = [line.rstrip("/") for line in out.stdout.decode("utf-8", "replace").splitlines() if line.endswith("/")]
    # A hidden folder is a tool's own cache (.gradle, .idea); generated code is not hidden.
    visible = [f for f in folders if not any(part.startswith(".") for part in f.split("/"))]
    return sorted(visible)[0] if visible else None


def _baseline_named_file(root, step, found):
    """A tracked file the step's baseline names, that the step runs for; else None."""
    import baseline as baseline_lib
    listing = set(baseline_lib._git_files(root))
    for loaded in baseline_lib.collect(root, [step]):
        for entry in loaded.entries:
            if not entry.file:
                continue
            rel = baseline_lib._named_path(root, loaded, entry.file)
            if rel in listing and os.path.isfile(os.path.join(root, rel)) and plan_step(step, rel, found).invocations:
                return rel
    return None


def _in_module(root, module, inner, found, listing):
    """Where the bad sample goes in `module`: the proof's own place inside its
    module, if `module` has that folder; else the folder of a file of the same
    kind (extension) the module holds, outside test folders where it can; else None."""
    prefix = "" if module.path in ("", ".") else module.path + "/"
    same = prefix + inner
    if os.path.isdir(os.path.join(root, os.path.dirname(same))):
        return same
    ext = os.path.splitext(inner)[1]
    folders = sorted({f.rsplit("/", 1)[0] for f in listing
                      if f.startswith(prefix) and "/" in f and os.path.splitext(f)[1] == ext
                      and found.owner(f) == module})
    if not folders:
        return None
    plain = [d for d in folders if not any("test" in part.lower() for part in d.split("/"))] or folders
    want = os.path.dirname(inner).split("/")

    def shared(folder):
        parts = folder[len(prefix):].split("/")
        n = 0
        while n < min(len(parts), len(want)) and parts[n] == want[n]:
            n += 1
        return n
    best = sorted(plain, key=lambda d: (-shared(d), len(d), d))[0]
    return best + "/" + os.path.basename(inner)


def _other_modules(root, rel, step, found):
    """[(module, path or None)] for every module but the proof's own, when there are several."""
    if found is None or not found.has_submodules or len(found.modules) < 2:
        return []
    owner = found.owner(rel)
    if owner is None:
        return []
    import modules as modules_lib
    listing = [f for f in modules_lib._git_files(root) if os.path.isfile(os.path.join(root, f))]
    inner = rel[len(owner.path) + 1:] if owner.path not in ("", ".") else rel
    return [(m, _in_module(root, m, inner, found, listing)) for m in found.modules if m != owner]


def _suppressed(root, step):
    import baseline as baseline_lib
    loaded = baseline_lib.collect(root, [step])
    return sum(b.total() for b in loaded), baseline_lib.ignored_count(root, loaded), any(
        e.file for b in loaded for e in b.entries)


def measure_step(root, step, found):
    m = Measure(step)
    proof = step.proof
    rel, expect = proof["file"], proof["expect"]
    if not inside(root, rel) or ".." in rel.replace("\\", "/").split("/"):
        m.problem = ("outside", rel)
        return m
    if os.path.lexists(os.path.join(root, rel)):
        m.problem = ("exists", rel)
        return m
    m.plan = plan_step(step, rel, found)
    if not m.plan.invocations:
        m.problem = ("never-runs", m.plan.skipped[0].reason if m.plan.skipped else "nothing would run")
        return m
    timeout = runner.DEFAULT_TIMEOUTS.get(step.gate)

    def run(the_plan):
        return runner.execute(the_plan, root, timeout=timeout)

    edit = step.gate == "edit"
    has_baseline = bool(step.baseline)
    owner = found.owner(rel) if found is not None else None
    near = owner.path if owner is not None and owner.path not in ("", ".") else ""
    r0 = r2 = r3 = r4 = r5 = r6 = None
    r6_named = []
    others = [] if edit else _other_modules(root, rel, step, found)
    reach = [(m, p) for m, p in others if p is not None and not os.path.lexists(os.path.join(root, p))
             and plan_step(step, p, found).invocations]
    ignored_at = named = rel3 = None
    snap1 = snap2 = None
    with cleanup_on_signal():
        if not edit:
            r0 = run(m.plan)
        full, created = plant(root, rel, proof["content"])
        try:
            m.planted = run(m.plan)
            snap1 = _read(full)
            r1b = run(m.plan)
            snap2 = _read(full)
        finally:
            unplant(full, created)
        if not edit:
            r2 = run(m.plan)
            ignored_at = _ignored_folder(root, near)
            rel3 = None
            if ignored_at:
                rel3 = ignored_at + "/" + os.path.basename(rel)
                if not os.path.lexists(os.path.join(root, rel3)):
                    plan3 = plan_step(step, rel3, found)
                    full3, created3 = plant(root, rel3, proof["content"])
                    try:
                        r3 = run(plan3) if plan3.invocations else None
                    finally:
                        unplant(full3, created3)
        if reach:
            r6, r6_named = _plant_all(root, step, found, reach, proof["content"], run, expect)
            if proof.get("clean") is not None and _count(r2, expect) > _count(r0, expect):
                # A tool that keeps removed files' results sees the good sample last there too.
                _plant_all(root, step, found, reach, proof["clean"], run)
        if proof.get("clean") is not None:
            full, created = plant(root, rel, proof["clean"])
            try:
                r4 = run(m.plan)
            finally:
                unplant(full, created)
        if not edit and has_baseline:
            named = _baseline_named_file(root, step, found)
            if named and r0 is not None and r0.passed:
                path = os.path.join(root, named)
                original = _read(path)
                try:
                    with open(path, "wb") as handle:
                        handle.write(b"\n" + original)
                    r5 = run(plan_step(step, named, found))
                finally:
                    with open(path, "wb") as handle:
                        handle.write(original)
                if not r5.passed:
                    run(plan_step(step, named, found))  # the tool sees the file as it is again

    # Counted against r0, so a finding the code already had is not taken for the sample.
    before = _count(r0, expect)
    m.caught = _caught(m.planted, expect, before)
    if r4 is not None:
        m.good = _count(r4, expect) <= before and (r4.passed or (r0 is not None and not r0.passed))
    v = m.verdicts
    # S1: the same planted file, twice.
    same = (m.planted.passed == r1b.passed) and (m.caught == _caught(r1b, expect, before))
    v["S1"] = (PASS, []) if same else (FAIL, ["with the bad sample planted, one run %s and the next %s" % (
        "failed" if not m.planted.passed else "passed", "failed" if not r1b.passed else "passed")])
    # S2: removed is gone.
    if edit:
        v["S2"] = (SKIP, ["an edit step checks only the file just written"])
    elif _count(r2, expect) > before or r2.passed != r0.passed:
        v["S2"] = (FAIL, ["after %s was removed, the step still reported `%s`" % (rel, expect)
                          if _count(r2, expect) > before else "after %s was removed, the verdict changed" % rel])
    else:
        v["S2"] = (PASS, [])
    # S3: nothing from files git ignores.
    suppressed, ignored, names_files = _suppressed(root, step) if has_baseline else (0, 0, False)
    if ignored:
        v["S3"] = (FAIL, ["%d baselined finding%s are in files git ignores" % (ignored, "" if ignored == 1 else "s")])
    elif r3 is not None and _names(r3, expect, rel3):
        v["S3"] = (FAIL, ["a bad sample in %s/, which git ignores, was reported" % ignored_at])
    elif edit:
        v["S3"] = (SKIP, ["an edit step runs only on the file written"])
    elif ignored_at is None and not has_baseline:
        v["S3"] = (SKIP, ["no folder git ignores here, and no baseline"])
    else:
        v["S3"] = (PASS, [])
    # S4: the bad sample is reported (D5), and the good one passes.
    if not m.caught:
        v["S4"] = (SKIP, ["the bad sample was not reported (see the proof check)"])
    elif proof.get("clean") is None:
        v["S4"] = (SKIP, ["no `clean`: the good sample is not proven"])
    else:
        v["S4"] = (PASS, []) if m.good else (FAIL, ["the good sample (`clean`) was reported, or failed the step"])
    # S6: every module reports a bad sample planted in it.
    if not others:
        v["S6"] = (SKIP, ["one module" if not edit else "an edit step checks only the file just written"])
    else:
        nothing = ["%s has no file like %s to check" % (mod.name, os.path.basename(rel)) for mod, p in others
                   if p is None]
        taken = ["%s: %s" % (mod.name, "%s is already there" % p if os.path.lexists(os.path.join(root, p))
                             else "the step does not run for %s" % p)
                 for mod, p in others if p is not None and (mod, p) not in reach]
        if not r6_named and _count(r6, expect) - before >= len(reach):
            missed = []  # the output names no file, but every sample was counted
        else:
            missed = [mod.name for mod, p in reach if p not in r6_named]
        m.unreached = missed
        if missed:
            v["S6"] = (FAIL, ["not reported in %s: a bad sample planted there passed" % ", ".join(missed)]
                       + nothing + taken)
        else:
            v["S6"] = (PASS, nothing + taken)
    # F1: a second fix changes nothing.
    if not (edit and step.fix):
        v["F1"] = (SKIP, ["no `fix` at this gate"])
    elif snap1 != snap2:
        v["F1"] = (FAIL, ["the second fix changed %s again" % rel])
    else:
        v["F1"] = (PASS, [])
    # B1: old quiet, new loud.
    if not has_baseline:
        v["B1"] = (SKIP, ["no baseline"])
    elif not suppressed:
        v["B1"] = (SKIP, ["the baseline is empty"])
    elif not r0.passed:
        # A finding in the code as it is (new, or moved out from under a
        # baseline keyed by path or line) is the code's to fix, not the
        # tool's contract broken (measured on Tasky, 2026-10-27).
        v["B1"] = (SKIP, ["the step fails on the code as it is, so its baseline cannot be judged; "
                          "fix the findings or record the baseline again"])
    elif not m.caught:
        v["B1"] = (FAIL, ["with the baseline recorded, a new finding (the bad sample) did not fail the step"])
    else:
        v["B1"] = (PASS, [])
    # B2: an unrelated edit.
    if not has_baseline:
        v["B2"] = (SKIP, ["no baseline"])
    elif not names_files:
        v["B2"] = (SKIP, ["the baseline names no files"])
    elif r5 is None:
        v["B2"] = (SKIP, ["no tracked file the baseline names is one the step runs for, or the step fails as it is"])
    elif not r5.passed:
        v["B2"] = (FAIL, ["one empty line added at the top of %s brought its baselined findings back" % named])
    else:
        v["B2"] = (PASS, [])
    return m


def _plant_all(root, step, found, reach, content, run, expect=None):
    """`content` at every path in `reach` at once, one run of the step over them all, then removed.

    (outcome, [the paths reported]). With `expect`, a path the run did not
    name is run again on its own before it is taken as missed: one command
    over several modules can stop at the first that fails
    (`./gradlew :a:x :b:x` without --continue), or be refused whole when one
    module lacks the task (measured on Runique, 2026-10-26), which says
    nothing of the rest. A tool that names no file but counted every sample
    reached them all, and is not run again.
    """
    planted = []
    try:
        for _, path in reach:
            planted.append(plant(root, path, content))
        outcome = run(runner.plan(_EveryInvocation(step), step.gate, [p for _, p in reach], found, widen=True,
                                  ignore_posture=True))
        if expect is None:
            return outcome, []
        named = [p for _, p in reach if _names(outcome, expect, p)]
        if not named and _count(outcome, expect) >= len(reach):
            return outcome, []  # measure_step weighs the count against the step's first run
        for _, path in reach:
            if path not in named and _names(run(runner.plan(_EveryInvocation(step), step.gate, [path], found,
                                                            widen=True, ignore_posture=True)), expect, path):
                named.append(path)
        return outcome, named
    finally:
        for full, created in reversed(planted):
            unplant(full, created)


def measure_all(root, config, found):
    """label -> Measure, for every step with a proof; {} when the modules could not be found."""
    if found is None:
        return {}
    return {"%s/%s" % (s.gate, s.name): measure_step(root, s, found) for s in config.steps() if s.proof}


def agreement(measured):
    """S5: name -> (verdict, [detail]) for each step name proven at more than one gate."""
    by_name = {}
    for m in measured.values():
        if m.problem is None:
            by_name.setdefault(m.step.name, []).append(m)
    result = {}
    for name, ms in sorted(by_name.items()):
        if len(ms) < 2:
            continue
        gates = " and ".join(m.step.gate for m in ms)
        caught = {m.step.gate: m.caught for m in ms}
        good = {m.step.gate: m.good for m in ms if m.good is not None}
        if len(set(caught.values())) > 1:
            result[name] = (FAIL, ["the bad sample: %s" % ", ".join(
                "%s %s" % (g, "reports it" if c else "passes it") for g, c in sorted(caught.items()))], gates)
        elif len(set(good.values())) > 1:
            result[name] = (FAIL, ["the good sample: %s" % ", ".join(
                "%s %s" % (g, "passes it" if ok else "reports it") for g, ok in sorted(good.items()))], gates)
        else:
            result[name] = (PASS, [], gates)
    return result


def zero_floors(config, found):
    """V3: the modules coverage does not check, because their floor is 0."""
    if not config.coverage_report or found is None:
        return []
    import coverage as coverage_lib
    return [m.name for m in found.modules if coverage_lib.floor_for(config, m) == 0]


def record(root, measured, gaps):
    """Write .prism/contracts.json: each step's verdicts, keeping its recorded origin."""
    data = load(root)
    steps = data.setdefault("steps", {})
    for label, m in measured.items():
        if m.problem is not None:
            continue
        entry = steps.setdefault(label, {})
        entry.setdefault("origin", "existing")
        entry["contracts"] = {cid: {"verdict": verdict, "detail": detail}
                              for cid, (verdict, detail) in m.verdicts.items()}
    data.setdefault("coverage", {})["V3"] = {"verdict": FAIL if gaps else PASS, "detail": gaps}
    save(root, data)
    return data
