#!/usr/bin/env python3
"""Print the given Gradle modules and every module that depends on them.

    "$PRISM_PY" .prism/recipes/gradle-deps.py dependents --root . :core:domain [...]
    "$PRISM_PY" .prism/recipes/gradle-deps.py all --root .

`dependents` prints its arguments and every module that reaches one of them,
transitively, one per line, sorted. It is what `modules.dependents` names in a
Gradle repository's prism.yml:

    dependents: '"$PRISM_PY" .prism/recipes/gradle-deps.py dependents --root . {modules}'

WHY IT EXISTS. Gradle builds a module's DEPENDENCIES, never its dependents, so
changing a signature in `:core:domain` left `:feature:auth:presentation`
broken while `:core:domain:build` passed. The gate must test the modules a
change REACHES, not only the one that was edited.

THE GRAPH IS READ, NEVER HARDCODED: settings.gradle(.kts) says which modules
exist, and each module's build file says which others it consumes, through
type-safe accessors (`projects.core.designSystem` is `:core:design-system`)
or `project(":core:design-system")`. Test-only and androidTest dependencies
count: a module whose tests no longer compile has not passed.

`--edges accessors` reads accessors only. That is exactly what 0.8.1 read, and
the golden scope test uses it to compare against 0.8.1's recorded scope; 0.8.1
missed `project(":x")` edges, which under-checks, so the default reads both.

A MODULE NOT IN settings passes through unchanged: the honest answer to "what
else does this reach" for something outside the graph is "nothing". NO
SETTINGS FILE AT ALL is an error, exit 1: then nothing can be answered, and
printing the input back would quietly verify a narrower scope than the change
reaches.

THIS FILE IS THE CONSUMER'S ONCE PLACED (`.prism/recipes/`). Python 3.8
standard library only; it imports nothing of PRISM's and runs no build.
"""
import argparse
import os
import re
import sys

# LF on stdout and stderr whatever the platform: PRISM splits this output into
# module names, and `:app\r` is not a module.
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

SETTINGS_FILES = ("settings.gradle.kts", "settings.gradle")
BUILD_FILES = ("build.gradle.kts", "build.gradle")

# `include(":a")`, `include(":a", ":b")`, `include ':a', ':b'` and
# `include(":a",\n ":b")`: every quoted string inside one include statement.
_INCLUDE_RE = re.compile(r"""^[ \t]*include\b[ \t]*(\((?P<paren>[^)]*)\)|(?P<bare>[^\n]*))""", re.M)
_QUOTED_RE = re.compile(r"""["']([^"']+)["']""")
_ACCESSOR_RE = re.compile(r"\bprojects\.([A-Za-z][A-Za-z0-9]*(?:\.[A-Za-z][A-Za-z0-9]*)*)")
_PROJECT_RE = re.compile(r"""\bproject\(\s*(?:path\s*[=:]\s*)?["'](:[^"']*)["']\s*\)""")


class NoSettings(Exception):
    pass


def module_dir(gradle_path):
    return gradle_path.lstrip(":").replace(":", "/")


def _camel(segment):
    """`design-system` -> `designSystem`, Gradle's accessor naming."""
    head, *rest = segment.split("-")
    return head + "".join(part[:1].upper() + part[1:] for part in rest)


def accessor_for(gradle_path):
    """`:core:design-system` -> `core.designSystem` (what follows `projects.`)."""
    return ".".join(_camel(segment) for segment in gradle_path.lstrip(":").split(":"))


def settings_file(root):
    for name in SETTINGS_FILES:
        path = os.path.join(root, name)
        if os.path.isfile(path):
            return path
    return None


def _strip_comments(text):
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    return re.sub(r"(?m)^\s*//.*$", "", text)


def all_modules(root):
    """Every Gradle path settings includes, in declaration order. Raises NoSettings."""
    path = settings_file(root)
    if path is None:
        raise NoSettings(root)
    try:
        with open(path, encoding="utf-8") as handle:
            text = _strip_comments(handle.read())
    except (OSError, UnicodeDecodeError) as error:
        raise NoSettings("%s (%s)" % (path, error))
    found = []
    for match in _INCLUDE_RE.finditer(text):
        body = match.group("paren") if match.group("paren") is not None else match.group("bare")
        for name in _QUOTED_RE.findall(body or ""):
            name = name if name.startswith(":") else ":" + name
            if name not in found:
                found.append(name)
    return found


def _build_text(root, gradle_path):
    for name in BUILD_FILES:
        try:
            with open(os.path.join(root, module_dir(gradle_path), name), encoding="utf-8") as handle:
                return handle.read()
        except (OSError, UnicodeDecodeError):
            continue
    return None


def dependency_graph(root, edges="all"):
    """{module: set(modules it depends on)} for every module in settings."""
    modules = all_modules(root)
    known = set(modules)
    by_accessor = {accessor_for(module): module for module in modules}
    graph = {}
    for module in modules:
        body = _build_text(root, module)
        found = set()
        if body is not None:
            for match in _ACCESSOR_RE.finditer(body):
                target = by_accessor.get(match.group(1))
                if target is not None and target != module:
                    found.add(target)
            if edges == "all":
                for target in _PROJECT_RE.findall(body):
                    if target in known and target != module:
                        found.add(target)
        graph[module] = found
    return graph


def with_dependents(seeds, root, edges="all"):
    """`seeds` plus every module that reaches one of them, transitively, sorted."""
    graph = dependency_graph(root, edges)
    reverse = {module: set() for module in graph}
    for module, dependencies in graph.items():
        for dependency in dependencies:
            reverse.setdefault(dependency, set()).add(module)
    closure = set(seeds)
    pending = list(seeds)
    while pending:
        current = pending.pop()
        for dependent in reverse.get(current, ()):
            if dependent not in closure:
                closure.add(dependent)
                pending.append(dependent)
    return sorted(closure)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = parser.add_subparsers(dest="cmd")
    dependents = sub.add_parser("dependents", help="the modules and everything depending on them")
    dependents.add_argument("--root", default=os.getcwd())
    dependents.add_argument("--edges", choices=("all", "accessors"), default="all")
    dependents.add_argument("--module", action="append", default=[])
    # Seeds on stdin too: zsh does not word-split an unquoted `$modules`, so a
    # shell caller's list could arrive as ONE argument; splitting here makes
    # every shell hand over the same list.
    dependents.add_argument("--stdin", action="store_true")
    dependents.add_argument("modules", nargs="*")
    listing = sub.add_parser("all", help="every module settings includes")
    listing.add_argument("--root", default=os.getcwd())
    args = parser.parse_args(argv)
    if args.cmd is None:
        parser.print_usage(sys.stderr)
        return 2
    root = os.path.abspath(args.root)
    try:
        if args.cmd == "dependents":
            seeds = list(args.module) + list(args.modules)
            if args.stdin:
                seeds.extend(token for line in sys.stdin for token in line.split())
            for module in with_dependents(seeds, root, args.edges):
                print(module)
        else:
            for module in sorted(all_modules(root)):
                print(module)
    except NoSettings:
        print("gradle-deps: there is no settings.gradle.kts or settings.gradle in %s, so the modules that "
              "depend on a change cannot be known; pass the repository root with --root." % root,
              file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
