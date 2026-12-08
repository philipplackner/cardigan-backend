#!/usr/bin/env python3
"""Record, count, group, list and drop the findings a repository's own tools suppress.

    baseline.py record [--root <repo>] [--step <name>]
    baseline.py count  [--root <repo>] [--step <name>]
    baseline.py group  [--root <repo>] [--step <name>]
    baseline.py list   --rule <rule> [--root <repo>] [--step <name>]
    baseline.py drop   (--rule <rule> | --module <name>) [--root <repo>] [--step <name>]

THE TOOL ENFORCES ITS OWN BASELINE; PRISM ONLY KEEPS THE BOOKS. A step in
prism.yml may say `baseline: {record: <cmd>, files: <pattern>}`: the command
that writes today's findings into the tool's own baseline file, and where that
file lands. detekt reads its SmellBaseline, ktlint its baseline.xml, ESLint its
eslint-suppressions.json, and each decides for itself which finding is
suppressed. PRISM never filters a tool's output against a list of its own: a
second list would disagree with the tool's, and the build would be the one that
was right. What PRISM adds is the part no tool offers in the same words: how
much is suppressed, by which rule, where, and a way to retire it.

THE FORMAT IS READ FROM THE CONTENT, NOT THE NAME. A detekt baseline is called
whatever the build script says. So the file is opened and recognised:

    detekt   <SmellBaseline> with <ID>Rule:signature</ID> entries
    ktlint   <baseline> with <file name><error line column source/></file>
    ESLint   {"<file>": {"<rule>": {"count": n}}}  (v9.24+ bulk suppressions)

Anything else is still a baseline -- `files` says so -- and is counted as
present but `unreadable`: PRISM reports that it exists and cannot say what is
in it, which is true, rather than calling it zero, which would not be.

A CORRUPT BASELINE IS AN ERROR, NEVER AN EMPTY ONE. A file that looks like
one of the three formats and does not parse stops every subcommand with exit 1
and the path. detekt fails every analysis on an invalid baseline and ESLint
refuses to start; reporting zero beside a build that cannot run would
contradict it for as long as nobody looked.

THE ONE DIRECTION THIS TOOL MOVES. `drop` removes suppression; `record` refuses
to write while ANY baseline file it would write already exists, and has no
--force. Re-recording over a baseline absorbs every violation written since the
last one -- quietly, permanently, in exactly the repositories where nobody would
notice. The workday operation subtracts; adding is something a person does on
purpose, by deleting the old file first.

A FILE LEFT EMPTY IS DELETED -- except a ktlint one. Somebody who worked a
baseline down to zero is in the good state, and an empty file left behind looks
like an install artefact nobody dared delete. But ktlint CREATES a missing
baseline from whatever it finds on its next run ("Baseline is created when not
existing", ktlint's CLI docs), so deleting an emptied ktlint baseline would let
the next run absorb every new violation. That one is kept, empty.

EXIT CODES. 0 ok; 1 error (one sentence on stderr); 2 usage; 3 absent: no
baseline file exists, so there is nothing to report. The FIRST LINE of `count`
is a contract that the doctor and `./prism status` read:

    suppressed=<N> files=<F> unreadable=<U>[ ignored=<I>]

Fields are only ever appended to it, and `ignored` only when it is not
zero: the suppressed findings in files git ignores (generated code), which
contract S3 says a step must not report. Whether a baseline survives an edit
is not a property of its format here: contract B2 measures it (ADR 0031).
"""
import argparse
import html
import json
import os
import posixpath
import re
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

# LF on stdout and stderr whatever the platform -- see lib/config.py for why.
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import config as config_lib  # noqa: E402
import modules as modules_lib  # noqa: E402
import runner  # noqa: E402

EXIT_OK = 0
EXIT_ERROR = 1
EXIT_USAGE = 2
EXIT_ABSENT = 3

# `record` walks the gates in this order, so a step named at turn and at push
# records once, under the gate that runs it first in a working day.
GATE_ORDER = ("turn", "push", "commit", "edit")

# A record command builds the project; it gets the push gate's budget.
RECORD_TIMEOUT = runner.DEFAULT_TIMEOUTS["push"]

# What ktlint accepts as a baseline with nothing in it. Written instead of
# deleting the file, because ktlint regenerates a missing one (see above).
KTLINT_EMPTY = '<?xml version="1.0" encoding="utf-8"?>\n<baseline version="1.0">\n</baseline>\n'

SHOWN = 8  # existing paths listed when `record` refuses


class Problem(Exception):
    """A sentence for stderr and the exit code that goes with it."""

    def __init__(self, message, code=EXIT_ERROR, detail=()):
        super().__init__(message)
        self.code = code
        self.detail = list(detail)


class Corrupt(Exception):
    """The file is one of the readable formats and does not parse as it."""


class Entry:
    """One suppressed finding, or for ESLint one file's count for one rule."""

    def __init__(self, rule, location, weight=1, file=None):
        self.rule = rule
        self.location = location
        self.weight = weight
        self.file = file  # the file the finding is in, as the tool names it; detekt names none


class Baseline:
    """One baseline file: where it is, what format, and what it suppresses."""

    def __init__(self, root, rel):
        self.root = root
        self.rel = rel
        self.path = os.path.join(root, *rel.split("/"))
        self.format = None  # "detekt", "ktlint", "eslint", or None: unreadable
        self.text = None
        self.entries = []
        self.data = None  # ESLint's parsed JSON

    @property
    def readable(self):
        return self.format is not None

    def total(self):
        return sum(entry.weight for entry in self.entries)


# --- reading ----------------------------------------------------------------

def read(baseline):
    """Fill in `baseline`'s format and entries; raises Corrupt."""
    with open(baseline.path, "rb") as handle:
        raw = handle.read()
    try:
        text = raw.decode("utf-8")
    except UnicodeDecodeError:
        return baseline  # not text PRISM can read: present, unreadable
    baseline.text = text
    head = text.lstrip("﻿ \t\r\n")
    if head.startswith("{"):
        _read_eslint(baseline, text)
    elif head.startswith("<"):
        _read_xml(baseline, raw, text)
    return baseline


def _read_eslint(baseline, text):
    try:
        data = json.loads(text.lstrip("﻿"))
    except ValueError as error:
        raise Corrupt("it starts like JSON but does not parse (%s)" % error)
    if not isinstance(data, dict):
        return
    # Recognised only when EVERY value has the bulk-suppressions shape; another
    # tool's JSON file under the same pattern is unreadable, not ESLint's.
    for rules in data.values():
        if not isinstance(rules, dict):
            return
        for value in rules.values():
            if not isinstance(value, dict) or "count" not in value:
                return
    entries = []
    for name, rules in data.items():
        for rule, value in rules.items():
            count = value["count"]
            if isinstance(count, bool) or not isinstance(count, int) or count < 0:
                raise Corrupt("`%s` -> `%s` has count %r, which is not a whole number" % (name, rule, count))
            entries.append(Entry(rule, name, count, file=name))
    baseline.format = "eslint"
    baseline.data = data
    baseline.entries = entries


def _read_xml(baseline, raw, text):
    try:
        root = ET.fromstring(raw)
    except ET.ParseError as error:
        # The root tag says which tool's file this was meant to be, even when
        # the rest does not parse; an unknown broken XML file stays unreadable.
        if re.search(r"<SmellBaseline\b", text) or re.search(r"<baseline\b", text):
            raise Corrupt("it does not parse as XML (%s)" % error)
        return
    if root.tag == "SmellBaseline":
        entries = []
        for block in root:
            for item in block.iter("ID"):
                value = (item.text or "").strip()
                if not value:
                    raise Corrupt("it has an empty <ID>")
                rule, _, signature = value.partition(":")
                entries.append(Entry(rule, signature))
        baseline.format = "detekt"
        baseline.entries = entries
    elif root.tag == "baseline":
        entries = []
        for item in root:
            if item.tag != "file" or not item.get("name"):
                raise Corrupt("<%s> under <baseline> is not a <file name=...>" % item.tag)
            for error in item:
                if error.tag != "error" or not error.get("source"):
                    raise Corrupt("an entry for %s has no `source` rule" % item.get("name"))
                entries.append(Entry(error.get("source"), "%s:%s:%s" % (
                    item.get("name"), error.get("line", "?"), error.get("column", "?")), file=item.get("name")))
        baseline.format = "ktlint"
        baseline.entries = entries


# --- editing ----------------------------------------------------------------
#
# The XML formats are edited as TEXT: the entries to drop are cut out where
# they stand, with the line they were on, so the file keeps the tool's own
# layout, order and line endings and the diff shows exactly what was retired.
# The result is parsed again before it is written; an edit that does not
# leave the expected entries is refused rather than written.

_DETEKT_ID = re.compile(r"(?:\r?\n[ \t]*)?<ID>([^<]*)</ID>")
_KTLINT_ERROR = re.compile(r"(?:\r?\n[ \t]*)?<error\b([^>]*?)(?:/>|>\s*</error>)")
_KTLINT_EMPTY_FILE = re.compile(r"(?:\r?\n[ \t]*)?<file\b[^>]*?(?:/>|>\s*</file>)")
_SOURCE = re.compile(r"""\bsource\s*=\s*(?:"([^"]*)"|'([^']*)')""")
_KTLINT_FILE = re.compile(r"(?:\r?\n[ \t]*)?<file\b([^>]*?)(?:/>|>.*?</file>)", re.S)
_NAME = re.compile(r"""\bname\s*=\s*(?:"([^"]*)"|'([^']*)')""")


def _never(_):
    return False


def _attribute(pattern, text):
    found = pattern.search(text)
    return html.unescape(found.group(1) if found.group(1) is not None else found.group(2)) if found else ""


def _without(baseline, drop, files=_never):
    """The file's text without every entry whose rule `drop(rule)` accepts, or whose file `files(name)` does."""
    if baseline.format == "eslint":
        data = {}
        for name, rules in baseline.data.items():
            if files(name):
                continue
            kept = {rule: value for rule, value in rules.items() if not drop(rule)}
            if kept:
                data[name] = kept
        # ESLint writes sorted keys, two-space indent; json.dumps with these
        # settings writes the same bytes, so a drop is a minimal diff.
        body = json.dumps(data, indent=2, ensure_ascii=False)
        return body + ("\n" if baseline.text.endswith("\n") else "")
    if baseline.format == "detekt":
        return _DETEKT_ID.sub(lambda m: "" if drop(html.unescape(m.group(1).strip()).partition(":")[0])
                              else m.group(0), baseline.text)

    text = _KTLINT_FILE.sub(lambda m: "" if files(_attribute(_NAME, m.group(1))) else m.group(0), baseline.text)
    text = _KTLINT_ERROR.sub(lambda m: "" if drop(_attribute(_SOURCE, m.group(1))) else m.group(0), text)
    return _KTLINT_EMPTY_FILE.sub("", text)


def write(path, text):
    """Atomically: a temporary file beside the target, then a rename over it."""
    directory = os.path.dirname(os.path.abspath(path)) or "."
    handle, temporary = tempfile.mkstemp(dir=directory, prefix=".prism-baseline-")
    try:
        with os.fdopen(handle, "wb") as out:
            out.write(text.encode("utf-8"))
        os.replace(temporary, path)
    except BaseException:
        if os.path.exists(temporary):
            os.unlink(temporary)
        raise


def drop_entries(baseline, drop=_never, files=_never):
    """Remove the entries whose rule `drop` accepts, or whose file `files` does (as the tool names it).

    Returns 'kept', 'removed' or 'emptied'.
    """
    remaining = sum(e.weight for e in baseline.entries if not drop(e.rule) and not (e.file and files(e.file)))
    if remaining == 0 and baseline.format != "ktlint":
        os.remove(baseline.path)
        return "removed"
    text = KTLINT_EMPTY if remaining == 0 else _without(baseline, drop, files)
    check = Baseline(baseline.root, baseline.rel)
    check.text = text
    try:
        if baseline.format == "eslint":
            _read_eslint(check, text)
        else:
            _read_xml(check, text.encode("utf-8"), text)
    except Corrupt as error:
        raise Problem("%s: the edited file would not parse (%s); nothing was written." % (baseline.rel, error))
    if check.format != baseline.format or check.total() != remaining:
        raise Problem("%s: the edit would leave %d entries instead of %d; nothing was written. The file's "
                      "layout is one PRISM cannot edit safely." % (baseline.rel, check.total(), remaining))
    write(baseline.path, text)
    return "emptied" if remaining == 0 else "kept"


# --- finding the files ------------------------------------------------------

def load_config(root):
    try:
        return config_lib.load(None, root)
    except config_lib.ConfigError as error:
        raise Problem(error.errors[0], detail=error.errors[1:])


def baseline_steps(config, step=None):
    """The steps that declare `baseline`, turn first, optionally one name only."""
    chosen = [s for gate in GATE_ORDER for s in config.gates[gate] if s.baseline]
    if step is not None:
        chosen = [s for s in chosen if s.name == step]
        if not chosen:
            raise Problem("no step named `%s` declares a `baseline` in .prism/prism.yml." % step)
    return chosen


def patterns_of(step):
    files = step.baseline["files"]
    return [files] if isinstance(files, str) else list(files)


def _git_files(root):
    """Tracked files, plus untracked ones git does not ignore: the same view as modules."""
    out = subprocess.run(["git", "-C", root, "ls-files", "-z", "--cached", "--others", "--exclude-standard"],
                         stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=False)
    if out.returncode != 0:
        raise Problem("git could not list the files in %s, so the baselines cannot be found: %s"
                      % (root, out.stderr.decode("utf-8", "replace").strip()))
    return [p for p in out.stdout.decode("utf-8", "replace").split("\0") if p]


def _named_path(root, baseline, name):
    """Where a file a baseline names is, relative to the root.

    Tools name files relative to different folders: ESLint to its config's,
    ktlint-gradle to its module's (the folder holding config/ktlint/), so the
    first folder up from the baseline where the file exists wins. A generated
    file may be gone (a clean build); then the tool's own folder is used.
    """
    name = name.replace("\\", "/")
    if os.path.isabs(name):
        rel = os.path.relpath(name, root).replace(os.sep, "/")
        return None if rel.startswith("../") else rel
    folder = os.path.dirname(baseline.rel)
    folders = []
    while True:
        folders.append(folder)
        if not folder:
            break
        folder = os.path.dirname(folder)
    for candidate in folders:
        rel = posixpath.normpath(posixpath.join(candidate, name))
        if os.path.exists(os.path.join(root, *rel.split("/"))):
            return rel
    own = os.path.dirname(baseline.rel)
    if baseline.format == "ktlint" and own.endswith("config/ktlint"):
        own = posixpath.dirname(posixpath.dirname(own))
    return posixpath.normpath(posixpath.join(own, name))


def ignored_count(root, loaded):
    """How many suppressed findings are in files git ignores: generated code, which no one edits."""
    paths = {}
    # A baseline git ignores is not the repository's; neither are the files it names.
    unowned = _ignored(root, [b.rel for b in loaded])
    for baseline in [b for b in loaded if b.rel not in unowned]:
        for entry in baseline.entries:
            if entry.file:
                rel = _named_path(root, baseline, entry.file)
                if rel and not rel.startswith("../"):
                    paths.setdefault(rel, []).append(entry.weight)
    return sum(sum(paths[p]) for p in _ignored(root, list(paths)) if p in paths)


def _ignored(root, rels):
    """The paths among `rels` that git ignores; none when git cannot say, never a reason to fail."""
    if not rels:
        return set()
    out = subprocess.run(["git", "-C", root, "check-ignore", "--stdin", "-z"], input="\0".join(rels).encode("utf-8"),
                         stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=False)
    if out.returncode not in (0, 1):
        return set()
    return {p for p in out.stdout.decode("utf-8", "replace").split("\0") if p}


def matching_files(root, patterns, listing=None):
    """Repository-relative paths, `/`-separated and sorted, of existing files matching `patterns`.

    git's view keeps node_modules and build output out. A pattern with no
    wildcard is ALSO looked up directly, so a baseline somebody gitignored is
    still found -- above all by `record`, whose refusal must not miss one.
    """
    if listing is None:
        listing = _git_files(root)
    found = {p for p in listing if modules_lib.matches(p, patterns)}
    for pattern in patterns:
        if not re.search(r"[*?\[{]", pattern):
            found.add(pattern)
    return sorted(p for p in found if os.path.isfile(os.path.join(root, *p.split("/"))))


def collect(root, steps):
    """Every baseline file of `steps`, read. Raises Problem on the first corrupt one."""
    patterns = [p for step in steps for p in patterns_of(step)]
    if not patterns:
        return []
    loaded = []
    for rel in matching_files(root, patterns):
        baseline = Baseline(root, rel)
        try:
            read(baseline)
        except Corrupt as error:
            raise Problem("%s is a corrupt baseline: %s. The tool fails on it too, so this is a broken build, "
                          "not an empty baseline; fix the file or delete it." % (rel, error))
        except OSError as error:
            raise Problem("%s cannot be read (%s)." % (rel, error.strerror))
        loaded.append(baseline)
    return loaded


def owners(root, config):
    try:
        found = modules_lib.discover(root, config)
    except modules_lib.ModuleError as error:
        raise Problem(str(error).replace("prism: ", "", 1))
    return found


def owner_name(found, rel):
    module = found.owner(rel)
    return module.name if module is not None else "."


def note_unreadable(loaded):
    for baseline in loaded:
        if not baseline.readable:
            sys.stderr.write("baseline: %s: format not readable; it is counted as present and skipped here.\n"
                             % baseline.rel)


def size(baseline):
    return str(baseline.total()) if baseline.readable else "unreadable"


# --- subcommands ------------------------------------------------------------

def cmd_record(root, args):
    config = load_config(root)
    steps = baseline_steps(config, args.step)
    if not steps:
        names = [step.name for gate in ("edit", "turn", "commit", "push") for step in config.gates.get(gate, [])]
        names = list(dict.fromkeys(names))
        raise Problem("no step in .prism/prism.yml declares a `baseline`, so there is nothing to record.%s "
                      "A linter that keeps a baseline (detekt, ktlint-gradle, ESLint 9.24+) adds one; see "
                      ".prism/CONFIG.md, \"Baselines\"."
                      % (" The steps here (%s) keep none: a build or test failure is never accepted as old."
                         % ", ".join(names) if names else ""))

    # ALL OR NOTHING, decided before anything runs. Recording the steps whose
    # files are absent and skipping the rest would leave a tree half recorded
    # today and half by an older run, with nothing saying which is which.
    listing = _git_files(root)
    patterns = [p for step in steps for p in patterns_of(step)]
    existing = matching_files(root, patterns, listing)
    if existing:
        shown = ["  %s" % rel for rel in existing[:SHOWN]]
        if len(existing) > SHOWN:
            shown.append("  ... and %d more" % (len(existing) - SHOWN))
        raise Problem(
            "%d baseline file%s already exist%s, so nothing was recorded:" % (
                len(existing), "" if len(existing) == 1 else "s", "s" if len(existing) == 1 else ""),
            detail=shown + [
                "Recording over a baseline absorbs every violation written since it was made, and nothing",
                "reports that it happened. Drop them first with `./prism baseline drop --rule <rule>` or",
                "`./prism baseline drop --module <name>`, or delete them yourself.",
            ])

    found = owners(root, config)
    # One run per distinct command: two steps that share a tool's baseline
    # (detekt at turn and at push) must not record it twice.
    batches = []
    for step in steps:
        command = step.baseline["record"]
        for batch in batches:
            if batch[0] == command:
                batch[1].append(step)
                break
        else:
            batches.append((command, [step]))

    env = dict(os.environ, PRISM_ROOT=root)
    env.setdefault("PRISM_PY", sys.executable)
    for command, members in batches:
        mode = config_lib.step_mode(command)
        if mode == "file":
            raise Problem("the `baseline.record` of `%s` uses {file}; a baseline is recorded for a module or the "
                          "repository, so use {module}, {modules} or no placeholder." % members[0].name)
        if mode == "modules":
            lines = [runner.expand(command, modules=found.modules)]
        elif mode == "module":
            lines = [runner.expand(command, module=m) for m in found.modules]
        else:
            lines = [command]
        names = ", ".join(sorted({s.name for s in members}))
        for line in lines:
            print("recording (%s): %s" % (names, line))
            sys.stdout.flush()
            step_env = dict(env, PRISM_GATE=members[0].gate, PRISM_STEP=members[0].name)
            result = runner.run_shell(line, root, timeout=RECORD_TIMEOUT, env=step_env)
            if result.status != 0:
                tail = result.output.rstrip().splitlines()[-20:]
                written = matching_files(root, patterns)
                raise Problem(
                    "the record command of %s failed (exit %s): %s" % (names, result.status, line),
                    detail=["| " + text for text in tail] + (
                        ["Files that now exist, written by what ran before it: %s" % ", ".join(written)]
                        if written else []))

    try:
        loaded = collect(root, steps)
    except Problem as problem:
        raise Problem("the record command ran, but " + str(problem), detail=problem.detail)
    if not loaded:
        print("No file matches %s after recording. Either nothing needed suppressing, or `baseline.files` "
              "does not match where the tool writes its baseline." % ", ".join(patterns))
        return EXIT_OK
    for baseline in loaded:
        print("  %s  %s  %s" % (owner_name(found, baseline.rel), baseline.rel, size(baseline)))
    print("Recorded %d suppressed finding%s in %d file%s." % (
        sum(b.total() for b in loaded), "" if sum(b.total() for b in loaded) == 1 else "s",
        len(loaded), "" if len(loaded) == 1 else "s"))
    return EXIT_OK


def cmd_count(root, args):
    """The first line is the contract; the per-file lines follow when there is more than one file."""
    config = load_config(root)
    loaded = collect(root, baseline_steps(config, args.step))
    if not loaded:
        print("suppressed=0 files=0 unreadable=0 (no baseline)")
        return EXIT_ABSENT
    ignored = ignored_count(root, loaded)
    print("suppressed=%d files=%d unreadable=%d%s" % (
        sum(b.total() for b in loaded), len(loaded), sum(1 for b in loaded if not b.readable),
        " ignored=%d" % ignored if ignored else ""))
    found = owners(root, config) if len(loaded) > 1 or any(b.readable and b.entries for b in loaded) else None
    splits = {b.rel: by_module(root, found, b) for b in loaded} if found else {}
    if len(loaded) > 1 or any(splits.values()):
        for baseline in loaded:
            print("  %s  %s  %s" % (owner_name(found, baseline.rel), baseline.rel, size(baseline)))
            for name, weight in splits.get(baseline.rel) or []:
                print("      %s  %d" % (name, weight))
    return EXIT_OK


def entry_owner(root, found, baseline, entry):
    """The module the file an entry names is in, or None: no file named, or none of the modules has it."""
    if not entry.file:
        return None
    rel = _named_path(root, baseline, entry.file)
    return found.owner(rel) if rel and not rel.startswith("../") else None


def by_module(root, found, baseline):
    """[(module, entries)] for a baseline naming files in modules other than its own; [] otherwise."""
    if not baseline.readable:
        return []
    own, weights = found.owner(baseline.rel), {}
    for entry in baseline.entries:
        module = entry_owner(root, found, baseline, entry)
        if module is not None:
            weights[module.name] = weights.get(module.name, 0) + entry.weight
    if not weights or set(weights) == {own.name if own is not None else None}:
        return []
    return sorted(weights.items())


def _loaded_or_absent(root, args):
    loaded = collect(root, baseline_steps(load_config(root), args.step))
    if not loaded:
        raise Problem("nothing is recorded: no baseline file exists.", code=EXIT_ABSENT)
    note_unreadable(loaded)
    return loaded


def cmd_group(root, args):
    loaded = _loaded_or_absent(root, args)
    counts = {}
    for baseline in loaded:
        for entry in baseline.entries:
            counts[entry.rule] = counts.get(entry.rule, 0) + entry.weight
    if not counts:
        raise Problem("nothing is suppressed in any readable baseline.", code=EXIT_ABSENT)
    # Highest first: one decision about the top rule retires the most entries.
    for rule, count in sorted(counts.items(), key=lambda kv: (-kv[1], kv[0])):
        print("%d %s" % (count, rule))
    return EXIT_OK


def cmd_list(root, args):
    loaded = _loaded_or_absent(root, args)
    shown = 0
    for baseline in loaded:
        for entry in sorted(baseline.entries, key=lambda e: e.location):
            if entry.rule != args.rule:
                continue
            extra = " (%d)" % entry.weight if entry.weight != 1 else ""
            print("%s  %s%s" % (baseline.rel, entry.location, extra))
            shown += 1
    if not shown:
        raise Problem("nothing is suppressed for `%s`; `./prism baseline group` lists the rules that are." % args.rule)
    return EXIT_OK


def cmd_drop(root, args):
    if args.module is not None:
        return drop_module(root, args)
    loaded = _loaded_or_absent(root, args)
    gone, remain, lines = 0, 0, []
    for baseline in loaded:
        if not baseline.readable:
            continue
        dropped = sum(e.weight for e in baseline.entries if e.rule == args.rule)
        remain += baseline.total() - dropped
        if not dropped:
            continue
        gone += dropped
        outcome = drop_entries(baseline, lambda rule: rule == args.rule)
        suffix = {"kept": "",
                  "removed": "; nothing left, file removed",
                  "emptied": "; nothing left, file kept empty because ktlint recreates a missing baseline"}[outcome]
        lines.append("  %s  %d dropped%s" % (baseline.rel, dropped, suffix))
    if not gone:
        raise Problem("dropped nothing for `%s`; `./prism baseline group` lists the rules that are recorded."
                      % args.rule)
    for line in lines:
        print(line)
    print("Dropped %d for %s from %d file%s; %d remain. Re-run the step's own command: green means they "
          "are genuinely fixed." % (gone, args.rule, len(lines), "" if len(lines) == 1 else "s", remain))
    return EXIT_OK


def drop_module(root, args):
    """Everything one module suppresses, retired, by FILE: what promoting a module means.

    A file belongs to the module that owns its path (the deepest one), so a
    nested module's baseline is its own, not its parent's. A corrupt file is
    retired too: deleting is the safe direction, and a promotion must not be
    blocked by the file it is about to remove.
    """
    config = load_config(root)
    found = owners(root, config)
    module = found.named(args.module)
    if module is None:
        raise Problem("`%s` is not a module here; the modules are: %s." % (
            args.module, " ".join(m.name for m in found.modules)))
    steps = baseline_steps(config, args.step)
    patterns = [p for step in steps for p in patterns_of(step)]
    rels = [rel for rel in (matching_files(root, patterns) if patterns else []) if found.owner(rel) == module]
    removed, total = [], 0
    for rel in rels:
        baseline = Baseline(root, rel)
        try:
            read(baseline)
            what = size(baseline)
        except (Corrupt, OSError):
            what = "corrupt"
        # A broken ktlint file is still ktlint's, and ktlint would recreate it.
        ktlint = baseline.format == "ktlint" or (
            what == "corrupt" and re.search(r"<baseline\b", baseline.text or "") is not None)
        if ktlint:
            if what != "corrupt" and baseline.total() == 0:
                continue  # already the empty form ktlint needs
            write(baseline.path, KTLINT_EMPTY)
            removed.append("  emptied %s (%s; kept because ktlint recreates a missing baseline)" % (rel, what))
        else:
            os.remove(baseline.path)
            removed.append("  removed %s (%s)" % (rel, what))
        total += baseline.total()
    # A baseline other modules share (one for the whole repository) holds this
    # module's entries too; they are retired from it by the files they name.
    notes = []
    for rel in (matching_files(root, patterns) if patterns else []):
        owner = found.owner(rel)
        if owner == module:
            continue
        baseline = Baseline(root, rel)
        try:
            read(baseline)
        except (Corrupt, OSError):
            continue
        if not baseline.readable or not baseline.entries:
            continue
        if not any(e.file for e in baseline.entries):
            if owner is None or module.path.startswith(owner.path + "/"):
                notes.append("  kept %s: it names no files, so the entries of %s in it cannot be told apart"
                             % (rel, modules_lib.spoken(module.name)))
            continue
        names = {e.file for e in baseline.entries if entry_owner(root, found, baseline, e) == module}
        if not names:
            continue
        trimmed = sum(e.weight for e in baseline.entries if e.file in names)
        drop_entries(baseline, files=lambda name, names=names: name in names)
        removed.append("  trimmed %s (%d for %s)" % (rel, trimmed, module.name))
        total += trimmed
    for line in notes:
        print(line)
    if not removed:
        print("nothing is suppressed in %s" % modules_lib.spoken(module.name))
        return EXIT_OK
    for line in removed:
        print(line)
    print("Dropped %d suppressed finding%s in %s. Re-run its steps: green means they are genuinely fixed."
          % (total, "" if total == 1 else "s", modules_lib.spoken(module.name)))
    return EXIT_OK


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = parser.add_subparsers(dest="command")

    def subject(name, helptext):
        cmd = sub.add_parser(name, help=helptext)
        cmd.add_argument("--root", default=os.getcwd(), help="the repository root (default: here)")
        cmd.add_argument("--step", help="only the baseline of the step with this name")
        return cmd

    subject("record", "run every step's `baseline.record`; refuses while any baseline exists")
    subject("count", "how much is suppressed; the first line is a contract")
    subject("group", "suppressed findings per rule, highest first")
    subject("list", "where one rule's suppressed findings are").add_argument("--rule", required=True)
    # Exactly one of --rule or --module: both together would read as "this rule
    # in that module", which is not what either does.
    what = subject("drop", "stop suppressing one rule, or everything in one module").add_mutually_exclusive_group(
        required=True)
    what.add_argument("--rule")
    what.add_argument("--module", help="a module name, as `modules.naming` spells it")

    args = parser.parse_args(argv)
    if not args.command:
        parser.print_help(sys.stderr)
        return EXIT_USAGE
    root = os.path.abspath(args.root)
    handler = {"record": cmd_record, "count": cmd_count, "group": cmd_group,
               "list": cmd_list, "drop": cmd_drop}[args.command]
    try:
        return handler(root, args)
    except Problem as problem:
        sys.stderr.write("baseline: %s\n" % problem)
        for line in problem.detail:
            sys.stderr.write("  %s\n" % line)
        return problem.code


if __name__ == "__main__":
    try:
        sys.exit(main())
    except BrokenPipeError:
        # The reader stopped (`./prism baseline count | head`): nothing is wrong,
        # so end quietly, with Python's flush at exit pointed at nothing.
        os.dup2(os.open(os.devnull, os.O_WRONLY), sys.stdout.fileno())
        sys.exit(1)
