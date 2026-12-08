#!/usr/bin/env python3
"""Where the code lives: discover the modules, and map changed files to them.

    modules.py list   [--root <repo>] [--file <prism.yml>]
    modules.py select [--root <repo>] [--file <prism.yml>] [--files <glob>]... < changed-paths

DISCOVERED, NEVER LISTED (ADR 0008). `modules.find` names a marker file, and
every folder holding one is a module, found again on every run. A module added
yesterday is checked today with no edit to PRISM.

The folders come from git, not from walking the disk: `git ls-files` over the
tracked and the untracked-but-not-ignored files. So a `package.json` inside
`node_modules/` or a `build.gradle.kts` copied into `build/` is never a module,
for the same reason it is never committed, and PRISM keeps no list of its own
of folders to skip.

THE ROOT. Without `find`, the whole repository is one module. With it, the
repository root is a module only when no other folder holds the marker; when
submodules exist, the root's own marker (a Gradle root build file, a monorepo's
package.json) is the build around them, not code to check.

ONE RULE, NO KEY: a changed file that belongs to no submodule -- one at the
root, or under a folder in `modules.ignore` such as build-logic -- re-checks
every module. The version catalog, the settings file and the convention plugins
change how every module builds while belonging to none of them, and in 0.8.1 an
edit there that mapped to no module verified nothing.

NAMES. `naming: path` (the default) names a module by its folder, `core/domain`;
`naming: colon` by Gradle's path, `:core:domain`. The root module is `.` and `:`
respectively.
"""
import argparse
import os
import re
import subprocess
import sys

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))


class ModuleError(Exception):
    """The module set cannot be determined; the gate must not guess."""


class Module:
    def __init__(self, name, path):
        self.name = name
        self.path = path  # repository-relative, "/"-separated; "." for the root

    def task(self, task):
        """`{modules:<task>}` for this module: `:core:domain:test`, or `:test` at a colon-named root."""
        if self.name == ":":
            return ":" + task
        return self.name + ":" + task

    def __repr__(self):
        return "Module(%r, %r)" % (self.name, self.path)

    def __eq__(self, other):
        return isinstance(other, Module) and (self.name, self.path) == (other.name, other.path)

    def __hash__(self):
        return hash((self.name, self.path))


# --- path patterns ----------------------------------------------------------
#
# One matcher for `files`, `modules.ignore` and `protect`. Patterns are relative
# to the repository root and use `/`: `*` stays inside one folder, `**` crosses
# folders, `?` is one character, `{a,b}` is either, `[...]` a character class.
# `src/**` matches everything under src; `**/*.kt` every Kotlin file anywhere.

_GLOB_CACHE = {}


def glob_regex(pattern):
    cached = _GLOB_CACHE.get(pattern)
    if cached is not None:
        return cached
    out = []
    i = 0
    depth = 0
    while i < len(pattern):
        ch = pattern[i]
        if pattern.startswith("**/", i):
            out.append("(?:.*/)?")
            i += 3
            continue
        if pattern.startswith("**", i):
            out.append(".*")
            i += 2
            continue
        if ch == "*":
            out.append("[^/]*")
        elif ch == "?":
            out.append("[^/]")
        elif ch == "{":
            out.append("(?:")
            depth += 1
        elif ch == "}" and depth:
            out.append(")")
            depth -= 1
        elif ch == "," and depth:
            out.append("|")
        elif ch == "[":
            end = pattern.find("]", i + 1)
            if end < 0:
                out.append(re.escape(ch))
            else:
                body = pattern[i + 1:end]
                if body.startswith("!"):
                    body = "^" + body[1:]
                out.append("[" + body.replace("\\", "\\\\") + "]")
                i = end
        else:
            out.append(re.escape(ch))
        i += 1
    out.append(")" * depth)
    compiled = re.compile("^" + "".join(out) + "$")
    _GLOB_CACHE[pattern] = compiled
    return compiled


def matches(path, patterns):
    """True when `path` matches any pattern; no patterns means everything matches."""
    if not patterns:
        return True
    return any(glob_regex(p).match(path) for p in patterns)


# --- discovery --------------------------------------------------------------

def _git_files(root):
    try:
        out = subprocess.run(
            ["git", "-C", root, "ls-files", "-z", "--cached", "--others", "--exclude-standard"],
            stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=False)
    except OSError as error:
        raise ModuleError("prism: cannot run git to find the modules (%s)." % error)
    if out.returncode != 0:
        raise ModuleError("prism: git could not list the files in %s, so the modules cannot be found: %s"
                          % (root, out.stderr.decode("utf-8", "replace").strip()))
    return [p for p in out.stdout.decode("utf-8", "replace").split("\0") if p]


def _ignored(directory, patterns):
    """True when the folder, or a folder above it, matches `modules.ignore`."""
    if not patterns:
        return False  # `matches` treats no patterns as "everything"; here it is nothing
    parts = directory.split("/")
    for depth in range(1, len(parts) + 1):
        if matches("/".join(parts[:depth]), patterns):
            return True
    return False


def spoken(name):
    """A module's name as a sentence says it: the root module is "the repository".

    Its name is "." (or ":" with naming: colon), which reads as punctuation in
    a sentence ("No current result for .."). Columns and copy-pasteable
    commands keep the name itself.
    """
    return "the repository" if name in (".", ":") else name


def _name(path, naming):
    if naming == "colon":
        return ":" if path == "." else ":" + path.replace("/", ":")
    return path


class Modules:
    """The modules of one repository, and the mapping from a changed file to them."""

    def __init__(self, modules, naming, has_submodules):
        # Longest path first, so a nested module wins over the one around it.
        self.modules = sorted(modules, key=lambda m: m.path)
        self._by_depth = sorted(modules, key=lambda m: (-len(m.path), m.path))
        self._by_name = {m.name: m for m in modules}
        self.naming = naming
        self.has_submodules = has_submodules

    def named(self, name):
        return self._by_name.get(name)

    def owner(self, path):
        """The module a file belongs to, or None when it belongs to no submodule."""
        if not self.has_submodules:
            return self.modules[0]
        for module in self._by_depth:
            if path.startswith(module.path + "/"):
                return module
        return None

    def select(self, changed, patterns=None, widen=True):
        """(modules, widened): the modules owning the changed files that match `patterns`.

        `widened` is True when a matching file belongs to no submodule, and then
        every module is returned. With `widen=False` such a file is passed over
        instead (the subagent gate).
        """
        hits = [p for p in changed if p and matches(p, patterns)]
        chosen = set()
        for path in hits:
            module = self.owner(path)
            if module is None:
                if not widen:
                    continue
                return list(self.modules), True
            chosen.add(module)
        return sorted(chosen, key=lambda m: m.path), False


def discover(root, config):
    """The repository's modules, per `config` (a config.Config)."""
    naming = config.naming
    if not config.find:
        return Modules([Module(_name(".", naming), ".")], naming, False)
    marker = config.find
    found = set()
    for path in _git_files(root):
        if path.rsplit("/", 1)[-1] != marker:
            continue
        if not os.path.isfile(os.path.join(root, path)):
            continue  # tracked, but deleted in the working tree
        directory = path.rsplit("/", 1)[0] if "/" in path else "."
        if directory != "." and _ignored(directory, config.ignore):
            continue
        found.add(directory)
    submodules = sorted(d for d in found if d != ".")
    if not submodules:
        if "." not in found:
            raise ModuleError("prism: no folder holds %s, so there are no modules to check. Fix `modules.find` "
                              "in .prism/prism.yml, or remove `modules` to check the repository as one module."
                              % marker)
        return Modules([Module(_name(".", naming), ".")], naming, False)
    return Modules([Module(_name(d, naming), d) for d in submodules], naming, True)


def with_dependents(found, chosen, command, root, run_shell):
    """`chosen` plus every module `command` says depends on them.

    `command` is `modules.dependents` with `{modules}` in it; `run_shell` is
    runner.run_shell. A command that fails, or prints a name that is not a
    module, is an error: verifying the narrower scope instead is how a broken
    consumer went green in 0.8.1 before dependents existed.
    """
    if not command or not chosen:
        return list(chosen)
    import runner
    line = runner.expand(command, modules=chosen)
    result = run_shell(line, root, timeout=None)
    if result.status != 0:
        raise ModuleError("prism: `modules.dependents` failed (exit %s), so PRISM cannot tell which modules the "
                          "change reaches:\n  %s\n%s" % (result.status, line, result.output.rstrip()))
    out = {m.name: m for m in chosen}
    for token in result.output.split():
        module = found.named(token)
        if module is None:
            raise ModuleError("prism: `modules.dependents` printed `%s`, which is not a module here. It must print "
                              "module names, one per line, as `modules.naming` spells them:\n  %s" % (token, line))
        out[module.name] = module
    return sorted(out.values(), key=lambda m: m.path)


def main(argv=None):
    import config as config_lib
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = parser.add_subparsers(dest="cmd", required=True)
    for name in ("list", "select"):
        cmd = sub.add_parser(name)
        cmd.add_argument("--root", default=os.getcwd())
        cmd.add_argument("--file")
        if name == "select":
            cmd.add_argument("--files", action="append", default=[])
    args = parser.parse_args(argv)
    try:
        config = config_lib.load(args.file, None if args.file else args.root)
        found = discover(args.root, config)
    except (config_lib.ConfigError, ModuleError) as error:
        sys.stderr.write("%s\n" % error)
        return 1
    if args.cmd == "list":
        for module in found.modules:
            print(module.name)
        return 0
    changed = [line.strip() for line in sys.stdin if line.strip()]
    chosen, widened = found.select(changed, args.files or None)
    if widened:
        sys.stderr.write("prism: a changed file belongs to no submodule; every module is in scope.\n")
    for module in chosen:
        print(module.name)
    return 0


if __name__ == "__main__":
    sys.exit(main())
