#!/usr/bin/env python3
"""What a `git commit` is about to hold, worked out before it runs.

    commit_predict.py predict --root <repo>  < chain.json

`chain.json` is the JSON of push_detect.py's `commit verify <json>` line: the
commit's git options and arguments, the commands before it in the same command
line, and why the classifier already knows it cannot be predicted, if it does.
Prints one JSON object:

    files          the paths the commit will hold (both paths of a rename)
    unpredictable  why the commit could not be computed, or null; the gate then
                   checks every uncommitted and untracked change (`fallback`)
    refuse         paths staged and then changed again that the command does
                   not stage again: the steps would check content the commit
                   does not hold
    left_out       untracked or unstaged paths the commit leaves behind (the gate
                   narrows them to the modules it checks and reports them)

NOTHING IS WRITTEN. The index, the working tree and the stash are read, never
changed (ADR 0038): `git status` runs with --no-optional-locks, and every
chained `git add` is replayed with --dry-run, which lets git resolve its own
pathspecs, ignore rules and magic instead of a second copy of them here.
Measured on git 2.50.1: `add --dry-run` prints repo-relative paths, raw, as
`add '<path>'` or `remove '<path>'`, under -C too, and leaves .git/index alone.

WHEN IN DOUBT, CHECK MORE. Anything this cannot replay without running it is
`unpredictable`, and the gate checks every uncommitted change instead: a
superset of the commit, never a subset.
"""
import argparse
import json
import os
import subprocess
import sys

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

# Commands before the commit that change what is staged in ways a dry run
# cannot replay in sequence; the classifier lets them through as non-writers.
_RESTAGING = {"reset", "rm", "mv", "restore"}
# `git add` modes that ask a person, or read their list from elsewhere.
_INTERACTIVE_ADD = {"-p", "--patch", "-i", "--interactive", "-e", "--edit"}
# Characters the shell would have expanded before git saw the argument. The
# tokens arrive unquoted, so a quoted git pathspec glob (`'*.kt'`) looks the
# same as a shell glob; both fall back, which only ever checks more.
_SHELL_EXPANDED = set("$`*?[")

# git commit options that take a value: short (the value may be attached, `-mx`)
# and long (`--message=x` or `--message x`).
_COMMIT_SHORT_VALUE = set("mFCct")
# Short options whose value is optional and, when given, attached: `-uno`, `-Skey`.
_COMMIT_SHORT_OPTIONAL = set("uS")
_COMMIT_LONG_VALUE = {"--message", "--file", "--reuse-message", "--reedit-message", "--author",
                      "--date", "--template", "--cleanup", "--fixup", "--squash", "--trailer"}
# Long options with an optional value, which must then be attached with `=`.
_COMMIT_LONG_OPTIONAL = {"--untracked-files", "--gpg-sign"}


class Unpredictable(Exception):
    """The commit cannot be computed; the gate checks every uncommitted change."""


def _git(root, *args, options=()):
    result = subprocess.run(["git", "--no-optional-locks"] + list(options) + list(args), cwd=root,
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    return result.returncode, result.stdout.decode("utf-8", "surrogateescape"), \
        result.stderr.decode("utf-8", "replace")


def status(root):
    """{path: (X, Y)} from `git status --porcelain=v1 -z -uall`, plus {new: old} for renames."""
    code, out, err = _git(root, "status", "--porcelain=v1", "-z", "-uall")
    if code != 0:
        raise Unpredictable("git status failed: %s" % err.strip())
    entries, renames = {}, {}
    fields = out.split("\0")
    index = 0
    while index < len(fields):
        field = fields[index]
        index += 1
        if len(field) < 4:
            continue
        x, y, path = field[0], field[1], field[3:]
        entries[path] = (x, y)
        if x in "RC":
            renames[path] = fields[index]
            index += 1
    return entries, renames


def parse_commit_args(args):
    """(flags, pathspecs): the flags that change what is committed, and the paths named."""
    flags, paths = set(), []
    index = 0
    while index < len(args):
        arg = args[index]
        index += 1
        if arg == "--":
            paths.extend(args[index:])
            break
        if arg.startswith("--"):
            name = arg.split("=", 1)[0]
            if name == "--pathspec-from-file":
                raise Unpredictable("the commit reads its paths from a file")
            if name in _COMMIT_LONG_VALUE and "=" not in arg:
                index += 1
            elif name in ("--all", "--include", "--only", "--amend", "--allow-empty", "--dry-run"):
                flags.add(name)
            continue
        if arg.startswith("-") and len(arg) > 1:
            for position, letter in enumerate(arg[1:]):
                if letter in _COMMIT_SHORT_OPTIONAL:
                    break  # the rest of the word is its value, not more flags
                if letter in _COMMIT_SHORT_VALUE:
                    if position == len(arg) - 2:
                        index += 1  # the value is the next word
                    break  # otherwise the rest of the word is the value
                flags.add({"a": "--all", "i": "--include", "o": "--only"}.get(letter, "-" + letter))
            continue
        paths.append(arg)
    if paths and "--include" not in flags:
        flags.add("--only")  # `git commit <paths>` commits only those paths
    return flags, paths


def _dry_run_add(root, options, args):
    """The paths `git <options> add <args>` would stage or remove."""
    if any(arg in _INTERACTIVE_ADD for arg in args):
        raise Unpredictable("`git add` is interactive")
    if any(arg.startswith("--pathspec-from-file") for arg in args):
        raise Unpredictable("`git add` reads its paths from a file")
    if any(set(arg) & _SHELL_EXPANDED for arg in args + list(options)):
        raise Unpredictable("a `git add` argument is expanded by the shell")
    # A `git add` naming no path stages nothing by itself, so in a chain its
    # paths come from elsewhere: `... | xargs git add`, which the classifier
    # reads as a bare `git add` once it has stepped over `xargs`.
    if not [a for a in args if not a.startswith("-")] and \
            not {"-A", "--all", "-u", "--update", "--no-ignore-removal"} & set(args):
        raise Unpredictable("`git add` gets its paths from elsewhere (xargs)")
    code, out, err = _git(root, "add", "--dry-run", *args, options=options)
    if code != 0:
        raise Unpredictable("`git add --dry-run` failed: %s" % err.strip().splitlines()[0] if err.strip() else "")
    paths = set()
    for line in out.splitlines():
        for verb in ("add '", "remove '"):
            if line.startswith(verb) and line.endswith("'"):
                paths.add(line[len(verb):-1])
                break
        else:
            raise Unpredictable("`git add --dry-run` printed a line this cannot read: %r" % line)
    return paths


def _tracked_matches(root, options, pathspecs):
    """The tracked paths, repo-relative, that the commit's pathspecs name."""
    if any(set(p) & set("$`") for p in pathspecs):
        raise Unpredictable("a commit path is expanded by the shell")
    code, out, err = _git(root, "ls-files", "-z", "--full-name", "--", *pathspecs, options=options)
    if code != 0:
        raise Unpredictable("`git ls-files` failed: %s" % err.strip())
    return {p for p in out.split("\0") if p}


def _same_repository(root, options):
    if not any(o in ("-C", "--git-dir", "--work-tree") or o.startswith(("--git-dir=", "--work-tree="))
               for o in options):
        return True
    code, out, _ = _git(root, "rev-parse", "--show-toplevel", options=options)
    return code == 0 and os.path.realpath(out.strip()) == os.path.realpath(root)


def _amended(root, options):
    code, out, _ = _git(root, "diff-tree", "--no-commit-id", "--name-only", "-r", "--root", "HEAD",
                        options=options)
    if code != 0:
        raise Unpredictable("--amend, but HEAD has no commit to amend")
    return {p for p in out.splitlines() if p}


def predict(root, chain):
    """The prediction as a dict (see the module docstring)."""
    entries, renames = status(root)
    left_out_all = sorted(p for p, (x, y) in entries.items() if y != " ")
    try:
        if chain.get("unpredictable"):
            raise Unpredictable(chain["unpredictable"])
        options = chain.get("git") or []
        if not _same_repository(root, options):
            raise Unpredictable("the commit runs in another directory or repository")
        flags, pathspecs = parse_commit_args(chain.get("args") or [])

        restaged = set()
        for words in chain.get("before") or []:
            if not words or os.path.basename(words[0]).lower().split(".")[0] != "git":
                continue
            # The classifier's git parts: options up to the subcommand.
            cursor = 1
            while cursor < len(words) and words[cursor].startswith("-"):
                cursor += 2 if words[cursor] in ("-C", "-c", "--git-dir", "--work-tree") else 1
            if cursor >= len(words):
                continue
            subcommand, add_options = words[cursor], words[1:cursor]
            if subcommand in _RESTAGING:
                raise Unpredictable("`git %s` changes what is staged before the commit" % subcommand)
            if subcommand == "add":
                restaged |= _dry_run_add(root, add_options, words[cursor + 1:])

        staged = {p for p, (x, _) in entries.items() if x not in " ?!"}
        files = staged | restaged
        if "--all" in flags:
            tracked_changes = {p for p, (x, y) in entries.items() if x != "?" and y in "MDT"}
            files |= tracked_changes
            restaged |= tracked_changes
        if pathspecs:
            named = _tracked_matches(root, options, pathspecs)
            changed = {p for p, (x, y) in entries.items() if x not in " ?!" or y not in " ?!"}
            named &= changed
            files = (files | named) if "--include" in flags else named
            restaged |= named  # the commit stages a named path's working-tree content itself
        if "--amend" in flags:
            files |= _amended(root, options)
        files |= {renames[p] for p in files if p in renames}

        refuse = sorted(p for p in files
                        if p in entries and entries[p][0] in "MARCT" and entries[p][1] in "MDT"
                        and p not in restaged)
        return {"files": sorted(files), "unpredictable": None, "refuse": refuse,
                "left_out": [p for p in left_out_all if p not in files]}
    except Unpredictable as why:
        everything = set(entries) | set(renames.values())
        return {"files": sorted(everything), "unpredictable": str(why) or "the commit could not be computed",
                "refuse": [], "left_out": []}


def left_out_in(found, prediction):
    """The left-out paths that lie in a module owning a predicted file."""
    owners = {found.owner(p) for p in prediction["files"]} - {None}
    return [p for p in prediction["left_out"] if found.owner(p) in owners]


def refusal_message(paths):
    lines = ["COMMIT DENIED — staged, then changed again.", "",
             "These files were staged, then changed in the working tree, and this command does not",
             "stage them again, so PRISM's steps would check content the commit does not hold:", ""]
    lines += ["  %s" % p for p in paths]
    lines += ["", "Stage them again (`git add %s`) or undo the later change, then commit." % " ".join(paths)]
    return "\n".join(lines) + "\n"


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    sub = parser.add_subparsers(dest="cmd", required=True)
    cmd = sub.add_parser("predict")
    cmd.add_argument("--root", default=os.getcwd())
    args = parser.parse_args(argv)
    try:
        chain = json.loads(sys.stdin.read() or "{}")
    except ValueError as error:
        sys.stderr.write("commit_predict: the chain is not JSON: %s\n" % error)
        return 3
    try:
        prediction = predict(args.root, chain)
    except Unpredictable as why:
        # git status itself failed: nothing is known, and "cannot tell" blocks.
        sys.stderr.write("commit_predict: %s\n" % why)
        return 3
    print(json.dumps(prediction))
    return 0


if __name__ == "__main__":
    sys.exit(main())
