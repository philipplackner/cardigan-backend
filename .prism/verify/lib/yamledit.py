#!/usr/bin/env python3
"""The CLI's only way to change `.prism/prism.yml`.

    yamledit.py set    --file <prism.yml> --path '["posture", "steps", "detekt"]' --value '"enforce"'
    yamledit.py delete --file <prism.yml> --path '["posture", "modules", ":legacy"]'

`--path` and `--value` are JSON, because a module name like `:core:data` makes
any dotted spelling ambiguous.

FOUR SECTIONS, AND ONLY FOUR. The CLI may change `baseBranch`, `harness`,
`posture` and `coverage.floors`. Everything else in prism.yml is the person's,
and a request to touch it is refused here rather than trusted to every caller.

ONE SECTION IS REWRITTEN, THE REST ARE NOT TOUCHED. The edited top-level
section is re-emitted and spliced back in place of its old lines; every other
line of the file stays byte for byte as it was, comments included. Within the
edited section:

  - with ruamel.yaml importable, the section is re-emitted by its round-trip
    dumper, which keeps the section's comments;
  - without it, PRISM's own writer (yamlite.dump) re-emits the section, its
    comments are lost, and `Edit.warning` says so with the command that fixes
    it. ADR 0006: a missing package never blocks; it only costs comments.

NEVER AN INVALID FILE. The result is validated with config.py before it is
written, and written atomically, so a refused or interrupted edit leaves the
old file exactly as it was.
"""
import argparse
import copy
import io
import json
import os
import sys
import tempfile

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import config as config_lib  # noqa: E402
import yamlite  # noqa: E402

try:  # the round-trip editor, when the machine has it
    from ruamel.yaml import YAML as _RuamelYAML
except ImportError:
    _RuamelYAML = None

WRITABLE = ("baseBranch", "harness", "posture", "coverage")

INSTALL_HINT = "python3 -m pip install --user ruamel.yaml"


class EditError(Exception):
    """The edit was refused; the file is unchanged."""


class Edit:
    """What an edit did: the new text, and the warning to print, if any."""

    def __init__(self, text, warning=None, changed=True):
        self.text = text
        self.warning = warning
        self.changed = changed


def ruamel_available():
    return _RuamelYAML is not None and os.environ.get("PRISM_NO_RUAMEL") != "1"


def _check_path(path):
    if not path or not all(isinstance(p, str) and p for p in path):
        raise EditError("prism: the key to change must be a non-empty list of names.")
    if path[0] not in WRITABLE:
        raise EditError("prism: the CLI may change only baseBranch, harness, posture and coverage.floors "
                        "in prism.yml; `%s` is yours to edit by hand." % path[0])
    if path[0] == "coverage" and (len(path) < 2 or path[1] != "floors"):
        raise EditError("prism: the CLI may change only `coverage.floors` in the coverage section; "
                        "`report` and `produce` are yours to edit by hand.")


def _apply(data, path, value, delete):
    """Set or delete `path` in a plain dict; returns False when nothing changed."""
    node = data
    for key in path[:-1]:
        if not isinstance(node.get(key), dict):
            if delete:
                return False
            node[key] = {}
        node = node[key]
    last = path[-1]
    if delete:
        if last not in node:
            return False
        del node[last]
        return True
    if node.get(last, object()) == value and last in node:
        return False
    node[last] = value
    return True


def _prune(data, path):
    """Remove the mappings a delete left empty, up to the section itself."""
    for depth in range(len(path) - 1, 0, -1):
        node = data
        for key in path[:depth - 1]:
            node = node[key]
        key = path[depth - 1]
        if isinstance(node.get(key), dict) and not node[key] and depth > 1:
            del node[key]


# --- the section splice ------------------------------------------------------

def _top_level_blocks(lines):
    """{key: (start, end)} line ranges of each top-level key's block.

    A block is its `key:` line and every following line that is indented or
    blank. Column-0 comments directly before the next key belong to that key,
    so they are trimmed off the end of the block before.
    """
    starts = []
    for index, line in enumerate(lines):
        body = line.rstrip("\r\n")
        if body and body[0] not in " #\t-" and ":" in body:
            key_text = body.split(":", 1)[0].strip()
            if key_text.startswith(("'", '"')):
                key_text = key_text[1:-1]
            starts.append((key_text, index))
    blocks = {}
    for number, (key, start) in enumerate(starts):
        end = starts[number + 1][1] if number + 1 < len(starts) else len(lines)
        while end > start + 1 and (not lines[end - 1].strip() or lines[end - 1].startswith("#")):
            end -= 1
        blocks[key] = (start, end)
    return blocks


def _sequence_offset(text):
    """How far list dashes sit inside their key in this file: 2 (`  - x`) or 0 (`- x`)."""
    previous_indent = None
    for line in text.splitlines():
        stripped = line.lstrip(" ")
        if not stripped or stripped.startswith("#"):
            continue
        indent = len(line) - len(stripped)
        if stripped.startswith("- ") and previous_indent is not None:
            return 2 if indent > previous_indent else 0
        previous_indent = indent if stripped.rstrip().endswith(":") else None
    return 2


def _section_text_ruamel(original, path, value, delete):
    yaml = _RuamelYAML()
    yaml.preserve_quotes = True
    yaml.width = 4096
    offset = _sequence_offset(original)
    yaml.indent(mapping=2, sequence=2 + offset, offset=offset)
    document = yaml.load(original)
    node = document
    for key in path[:-1]:
        if key not in node or not hasattr(node[key], "keys"):
            if delete:
                break
            node[_quoted(key)] = {}
        node = node[key]
    else:
        if delete:
            node.pop(path[-1], None)
        elif path[-1] in node:
            node[path[-1]] = _quoted(value)
        else:
            node[_quoted(path[-1])] = _quoted(value)
    if delete:
        _prune_ruamel(document, path)
    # Dump the section alone, but through the document's own node so its
    # comments and flow style come along.
    stream = io.StringIO()
    section = type(document)()
    if path[0] in document:
        section[path[0]] = document[path[0]]
        _copy_comment(document, section, path[0])
    yaml.dump(section, stream)
    return stream.getvalue()


def _quoted(value):
    """A string ruamel would write bare but yamlite would quote (`:app`), double-quoted."""
    if isinstance(value, str) and yamlite.dump(value).startswith('"'):
        from ruamel.yaml.scalarstring import DoubleQuotedScalarString
        return DoubleQuotedScalarString(value)
    return value


def _copy_comment(source, target, key):
    """Carry the comment that ruamel attaches after a top-level key's line."""
    try:
        comment = source.ca.items.get(key)
        if comment is not None:
            target.ca.items[key] = comment
    except AttributeError:
        pass


def _prune_ruamel(document, path):
    for depth in range(len(path) - 1, 1, -1):
        node = document
        for key in path[:depth - 1]:
            if key not in node:
                return
            node = node[key]
        key = path[depth - 1]
        if key in node and hasattr(node[key], "keys") and not node[key]:
            del node[key]


def _splice(original, key, section_text):
    lines = original.splitlines(True)
    blocks = _top_level_blocks(lines)
    eol = "\r\n" if "\r\n" in original else "\n"
    section_lines = section_text.splitlines()
    # ruamel files the comment lines that sit between this section and the next
    # under this section's last value. In the original they stay outside the
    # block (see _top_level_blocks), so drop them here or they would appear twice.
    while section_lines and (not section_lines[-1].strip() or section_lines[-1].startswith("#")):
        section_lines.pop()
    new_lines = [line.rstrip("\r\n") + eol for line in section_lines]
    if key in blocks:
        start, end = blocks[key]
        if not any(not line.strip() for line in lines[start:end]):
            # ruamel keeps the line break after a commented value as part of
            # that comment, so a key added after it arrives with a blank line
            # in front. The section had none; it gets none.
            new_lines = [line for line in new_lines if line.strip()]
        return "".join(lines[:start] + new_lines + lines[end:])
    if not new_lines:
        return original
    if lines and not lines[-1].endswith(("\n", "\r")):
        lines[-1] += eol
    gap = [eol] if lines and lines[-1].strip() else []
    return "".join(lines + gap + new_lines)


def edit_text(original, path, value=None, delete=False, label="prism.yml"):
    """The new text of a prism.yml after one change; raises EditError."""
    _check_path(path)
    try:
        data, _ = yamlite.load(original)
    except yamlite.YamlError as error:
        raise EditError("prism: %s cannot be read, so it was not changed (line %d: %s)."
                        % (label, error.line, error.message))
    if data is None:
        data = {}
    if not isinstance(data, dict):
        raise EditError("prism: %s is not a mapping of keys, so it was not changed." % label)
    wanted = copy.deepcopy(data)
    if not _apply(wanted, path, value, delete):
        return Edit(original, changed=False)
    if delete:
        _prune(wanted, path)
    if path[0] in wanted and wanted[path[0]] in ({}, None):
        del wanted[path[0]]
    warning = None
    if ruamel_available():
        section = _section_text_ruamel(original, path, value, delete) if path[0] in wanted else ""
    else:
        section = yamlite.dump({path[0]: wanted[path[0]]}) if path[0] in wanted else ""
        warning = ("%s was edited without ruamel.yaml: comments and formatting in its `%s` section were "
                   "not preserved. Run: %s (see ./prism doctor)." % (label, path[0], INSTALL_HINT))
    result = _splice(original, path[0], section)
    try:
        written = yamlite.loads(result)
    except yamlite.YamlError as error:
        raise EditError("prism: the edit would have written a file PRISM cannot read back (line %d: %s); "
                        "%s was not changed." % (error.line, error.message, label))
    if (written or {}) != wanted:
        raise EditError("prism: the edit did not round-trip (the file would not say what was asked); "
                        "%s was not changed." % label)
    try:
        config_lib.parse(result, label)
    except config_lib.ConfigError as error:
        raise EditError("prism: the edit would make %s invalid, so it was not changed:\n%s"
                        % (label, "\n".join("  " + e for e in error.errors)))
    return Edit(result, warning)


def edit_file(path, keys, value=None, delete=False):
    """Change one value in a prism.yml file in place; returns the Edit."""
    try:
        with open(path, encoding="utf-8", newline="") as handle:
            original = handle.read()
    except OSError as error:
        raise EditError("prism: cannot read %s (%s)." % (path, error.strerror))
    result = edit_text(original, keys, value, delete, label=os.path.basename(path))
    if result.changed:
        directory = os.path.dirname(os.path.abspath(path))
        handle, temporary = tempfile.mkstemp(prefix=".prism-yml-", dir=directory)
        try:
            with os.fdopen(handle, "w", encoding="utf-8", newline="") as out:
                out.write(result.text)
            os.replace(temporary, path)
        except OSError as error:
            try:
                os.remove(temporary)
            except OSError:
                pass
            raise EditError("prism: cannot write %s (%s); it was not changed." % (path, error.strerror))
    return result


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = parser.add_subparsers(dest="cmd", required=True)
    for name in ("set", "delete"):
        cmd = sub.add_parser(name)
        cmd.add_argument("--file", required=True)
        cmd.add_argument("--path", required=True, help="JSON list of keys")
        if name == "set":
            cmd.add_argument("--value", required=True, help="JSON value")
    args = parser.parse_args(argv)
    try:
        keys = json.loads(args.path)
        value = json.loads(args.value) if args.cmd == "set" else None
    except ValueError as error:
        sys.stderr.write("prism: --path and --value must be JSON (%s).\n" % error)
        return 2
    try:
        result = edit_file(args.file, keys, value, delete=args.cmd == "delete")
    except EditError as error:
        sys.stderr.write("%s\n" % error)
        return 1
    if result.warning:
        sys.stderr.write(result.warning + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
