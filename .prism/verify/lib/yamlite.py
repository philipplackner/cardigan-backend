#!/usr/bin/env python3
"""A strict YAML subset: the format of `.prism/prism.yml`.

PRISM reads its one configuration file on every gate, and a gate must never
depend on a package the machine may not have. So the gates read through this
file, which needs nothing but the standard library. The CLI edits through
ruamel.yaml when it is importable (comments survive) and falls back to `dump`
here when it is not (comments are lost, and the CLI says so) -- see yamledit.py.

WHAT IS SUPPORTED, AND NOTHING ELSE:

  - block mappings and block sequences, indented with spaces;
  - flow mappings `{a: 1, b: [x, y]}` and flow sequences `[a, b]`, which may
    span several lines;
  - plain, 'single-quoted' and "double-quoted" scalars;
  - literal block scalars `|` and `|-`, for a long command;
  - `# comments`, whole-line or after a value;
  - true/false, null/~, integers and decimals; every other plain scalar is a
    string. A bare yes/no/on/off is refused: YAML 1.1 readers take it as
    true/false and YAML 1.2 readers as text, so it has no single meaning.

Anchors, aliases, tags, folded scalars, multi-line plain scalars, several
documents and tabs in indentation are refused with a sentence, never guessed
at. A file this reader accepts means the same thing to ruamel.yaml; that is the
one promise, and the test suite checks it against PyYAML when it is installed.

Every value's line is recorded, keyed by its path from the root, so the
validator can say `prism.yml:14: ...` instead of naming a key nobody can find.
"""
import re
import sys

# LF on stdout and stderr whatever the platform -- see lib/config.py for why.
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")


class YamlError(Exception):
    """A file this reader will not accept, with the 1-based line it is on."""

    def __init__(self, line, message):
        super().__init__("line %d: %s" % (line, message))
        self.line = line
        self.message = message


_INT = re.compile(r"^[-+]?[0-9]+$")
_FLOAT = re.compile(r"^[-+]?(?:[0-9]+\.[0-9]*|\.[0-9]+)$")
_TRUE = {"true", "True", "TRUE"}
_FALSE = {"false", "False", "FALSE"}
_NULL = {"null", "Null", "NULL", "~", ""}
# YAML 1.1 booleans. ruamel.yaml (1.2) reads them as text and PyYAML (1.1) as
# true/false, so a file using one bare would mean two things. Refused instead.
_AMBIGUOUS = {w for b in ("yes", "no", "on", "off") for w in (b, b.capitalize(), b.upper())}


def _plain(text, line):
    """A plain scalar's value: bool, None, int, float or the string itself."""
    if text in _TRUE:
        return True
    if text in _FALSE:
        return False
    if text in _NULL:
        return None
    if text in _AMBIGUOUS:
        raise YamlError(line, "%r means true or false to some YAML readers and text to others; "
                              "write true or false, or put it in quotes" % text)
    if _INT.match(text):
        return int(text)
    if _FLOAT.match(text):
        return float(text)
    first = text[0]
    if first in "&*":
        raise YamlError(line, "anchors and aliases (%s) are not supported; write the value out in full" % first)
    if first == "!":
        raise YamlError(line, "tags (%s) are not supported; remove the tag" % text.split()[0])
    if first in "@`%":
        raise YamlError(line, "a plain value cannot start with %r; put the value in quotes" % first)
    if first == ">":
        raise YamlError(line, "folded scalars (>) are not supported; use | or put the value on one line")
    if first in "]}":
        raise YamlError(line, "unexpected %r; a bracket is closed that was never opened" % first)
    return text


_ESCAPES = {'"': '"', "\\": "\\", "/": "/", "n": "\n", "t": "\t", "r": "\r", "0": "\0", "b": "\b", "e": "\x1b"}


def _scan_quoted(text, start, line):
    """Read the quoted scalar at text[start]; return (value, index after it)."""
    quote = text[start]
    out = []
    i = start + 1
    while i < len(text):
        ch = text[i]
        if quote == "'":
            if ch == "'":
                if text[i + 1:i + 2] == "'":
                    out.append("'")
                    i += 2
                    continue
                return "".join(out), i + 1
            out.append(ch)
            i += 1
            continue
        if ch == '"':
            return "".join(out), i + 1
        if ch == "\\":
            code = text[i + 1:i + 2]
            if code in _ESCAPES:
                out.append(_ESCAPES[code])
                i += 2
                continue
            if code == "u" and re.match(r"[0-9A-Fa-f]{4}$", text[i + 2:i + 6]):
                out.append(chr(int(text[i + 2:i + 6], 16)))
                i += 6
                continue
            raise YamlError(line, "unknown escape \\%s in a double-quoted value" % code)
        out.append(ch)
        i += 1
    raise YamlError(line, "a %s-quoted value is never closed" % ("single" if quote == "'" else "double"))


def _strip_comment(text, line):
    """Drop a trailing `# comment` that is not inside quotes."""
    i = 0
    in_flow = 0
    while i < len(text):
        ch = text[i]
        if ch in "'\"" and (i == 0 or text[i - 1] in " \t[{,:" or in_flow):
            _, i = _scan_quoted(text, i, line)
            continue
        if ch == "#" and (i == 0 or text[i - 1] in " \t"):
            return text[:i].rstrip()
        if ch in "[{":
            in_flow += 1
        elif ch in "]}" and in_flow:
            in_flow -= 1
        i += 1
    return text.rstrip()


def _find_colon(text, line):
    """Index of the `:` that separates a block key from its value, or -1."""
    i = 0
    if text[:1] in "'\"":
        _, i = _scan_quoted(text, 0, line)
        rest = text[i:].lstrip()
        if not rest.startswith(":"):
            return -1
        return text.index(":", i)
    while i < len(text):
        if text[i] == ":" and (i + 1 == len(text) or text[i + 1] == " "):
            return i
        i += 1
    return -1


def _key(text, line):
    text = text.strip()
    if not text:
        raise YamlError(line, "a key is missing before ':'")
    if text[0] in "'\"":
        value, end = _scan_quoted(text, 0, line)
        if text[end:].strip():
            raise YamlError(line, "unexpected text after the quoted key")
        return value
    if text[0] in "[{":
        raise YamlError(line, "a key must be a plain word, not a list or a mapping")
    if text[0] == "?":
        raise YamlError(line, "complex keys (?) are not supported")
    _plain(text, line)  # refuses anchors, tags and the like in a key too
    return text


class _Flow:
    """A recursive-descent reader for one flow collection (possibly multi-line)."""

    def __init__(self, text, lines, path, positions):
        self.text = text
        self.lines = lines  # line number of each character
        self.i = 0
        self.path = path
        self.positions = positions

    def line(self):
        return self.lines[min(self.i, len(self.lines) - 1)]

    def skip(self):
        while self.i < len(self.text) and self.text[self.i] in " \n":
            self.i += 1

    def value(self, path):
        self.skip()
        if self.i >= len(self.text):
            raise YamlError(self.line(), "a value is missing at the end of the line")
        self.positions[path] = self.line()
        ch = self.text[self.i]
        if ch == "[":
            return self.seq(path)
        if ch == "{":
            return self.map(path)
        if ch in "'\"":
            value, self.i = _scan_quoted(self.text, self.i, self.line())
            return value
        start = self.i
        while self.i < len(self.text):
            ch = self.text[self.i]
            if ch in ",[]{}":
                break
            if ch == ":" and (self.i + 1 == len(self.text) or self.text[self.i + 1] in " ,]}\n"):
                break
            self.i += 1
        raw = self.text[start:self.i].strip()
        if "\n" in raw:
            raise YamlError(self.lines[start], "a value inside [ ] or { } continues onto the next line; put it in quotes")
        return _plain(raw, self.lines[start]) if raw else None

    def seq(self, path):
        self.i += 1
        out = []
        while True:
            self.skip()
            if self.i < len(self.text) and self.text[self.i] == "]":
                self.i += 1
                return out
            out.append(self.value(path + (len(out),)))
            self.skip()
            if self.i < len(self.text) and self.text[self.i] == ",":
                self.i += 1
                continue
            if self.i < len(self.text) and self.text[self.i] == "]":
                continue
            raise YamlError(self.line(), "expected ',' or ']' in a [ ] list")

    def map(self, path):
        self.i += 1
        out = {}
        while True:
            self.skip()
            if self.i < len(self.text) and self.text[self.i] == "}":
                self.i += 1
                return out
            key_line = self.line()
            key = self.value(path + ("<key>",))
            self.positions.pop(path + ("<key>",), None)
            if isinstance(key, (dict, list)):
                raise YamlError(key_line, "a key must be a plain word, not a list or a mapping")
            key = "" if key is None else (key if isinstance(key, str) else _text_of(key))
            self.skip()
            if self.i < len(self.text) and self.text[self.i] == ":":
                self.i += 1
                if key in out:
                    raise YamlError(key_line, "the key %r appears twice" % key)
                out[key] = self.value(path + (key,))
                self.positions[path + (key,)] = self.positions.get(path + (key,), key_line)
            else:
                raise YamlError(key_line, "expected 'key: value' inside { }")
            self.skip()
            if self.i < len(self.text) and self.text[self.i] == ",":
                self.i += 1
                continue
            if self.i < len(self.text) and self.text[self.i] == "}":
                continue
            raise YamlError(self.line(), "expected ',' or '}' in a { } mapping")


def _text_of(value):
    """A non-string scalar used as a key, as the text that was written."""
    if value is True:
        return "true"
    if value is False:
        return "false"
    return str(value)


class _Block:
    def __init__(self, text):
        self.positions = {}
        self.rows = []  # (line number, indent, content without comment)
        raw_lines = text.split("\n")
        self.raw = raw_lines
        for number, raw in enumerate(raw_lines, 1):
            body = raw.rstrip("\r")
            stripped = body.lstrip(" \t")
            if not stripped or stripped.startswith("#"):
                continue
            if "\t" in body[:len(body) - len(stripped)]:
                raise YamlError(number, "indentation uses a tab; YAML allows spaces only")
            indent = len(body) - len(stripped)
            if indent == 0 and stripped.startswith("%"):
                raise YamlError(number, "directives (%) are not supported")
            self.rows.append((number, indent, body[indent:]))
        self._markers()
        self.pos = 0

    def _markers(self):
        markers = [row for row in self.rows if row[2] in ("---", "...") and row[1] == 0]
        for number, _, mark in markers:
            if mark == "..." or number != self.rows[0][0]:
                raise YamlError(number, "only one YAML document is allowed per file")
        self.rows = [row for row in self.rows if not (row[2] == "---" and row[1] == 0)]

    def content(self, index):
        number, _, text = self.rows[index]
        return _strip_comment(text, number)

    def parse(self):
        if not self.rows:
            return None
        value = self.node(self.rows[0][1], ())
        if self.pos < len(self.rows):
            number, indent, _ = self.rows[self.pos]
            raise YamlError(number, "this line is indented less than the block it belongs to, "
                                    "or more than the one before it")
        return value

    def node(self, indent, path):
        number, row_indent, _ = self.rows[self.pos]
        text = self.content(self.pos)
        # A key's own line wins: an error about `postur:` should point at it,
        # not at the first line of its value.
        self.positions.setdefault(path, number)
        if text == "-" or text.startswith("- "):
            return self.sequence(row_indent, path)
        if text[0] not in "[{" and _find_colon(text, number) >= 0:
            return self.mapping(row_indent, path)
        # A bare scalar or flow collection on its own line(s).
        self.pos += 1
        return self.inline(text, number, row_indent, path)

    def sequence(self, indent, path):
        out = []
        while self.pos < len(self.rows):
            number, row_indent, _ = self.rows[self.pos]
            if row_indent < indent:
                break
            if row_indent > indent:
                raise YamlError(number, "this line is indented more than the list item before it")
            text = self.content(self.pos)
            if not (text == "-" or text.startswith("- ")):
                # The list has ended; a `key:` here belongs to the mapping the
                # list was the value of, which decides whether it is allowed.
                break
            item_path = path + (len(out),)
            rest = text[1:].lstrip(" ")
            if not rest:
                self.pos += 1
                self.positions[item_path] = number
                if self.pos < len(self.rows) and self.rows[self.pos][1] > indent:
                    out.append(self.node(self.rows[self.pos][1], item_path))
                else:
                    out.append(None)
                continue
            # The item's content starts at a column of its own: rewrite this
            # row as if it began there, so `- name: x` followed by `  run: y`
            # reads as one mapping and `- - a` as a nested list.
            column = row_indent + (len(text) - len(rest))
            self.rows[self.pos] = (number, column, rest)
            out.append(self.node(column, item_path))
        return out

    def mapping(self, indent, path):
        out = {}
        while self.pos < len(self.rows):
            number, row_indent, _ = self.rows[self.pos]
            if row_indent < indent:
                break
            if row_indent > indent:
                raise YamlError(number, "this line is indented more than the key before it, "
                                        "but that key already has a value")
            text = self.content(self.pos)
            if text == "-" or text.startswith("- "):
                raise YamlError(number, "a list item sits beside keys at the same indent; "
                                        "indent the list under its key")
            colon = _find_colon(text, number)
            if colon < 0:
                raise YamlError(number, "expected 'key: value'; this line has no ': ' "
                                        "(a value that continues a line above must be on that line)")
            key = _key(text[:colon], number)
            if key in out:
                raise YamlError(number, "the key %r appears twice in this mapping" % key)
            value_text = text[colon + 1:].strip()
            key_path = path + (key,)
            self.positions[key_path] = number
            self.pos += 1
            if value_text in ("|", "|-"):
                out[key] = self.literal(indent, number, value_text == "|-")
                continue
            if value_text:
                out[key] = self.inline(value_text, number, indent, key_path)
                continue
            if self.pos < len(self.rows):
                next_number, next_indent, _ = self.rows[self.pos]
                next_text = self.content(self.pos)
                if next_indent > indent:
                    out[key] = self.node(next_indent, key_path)
                    continue
                if next_indent == indent and (next_text == "-" or next_text.startswith("- ")):
                    out[key] = self.sequence(indent, key_path)
                    continue
            out[key] = None
        return out

    def literal(self, indent, number, strip):
        lines = []
        block_indent = None
        while self.pos < len(self.rows) and self.rows[self.pos][1] > indent:
            self.pos += 1
        # Read the raw lines, so blank lines and `#` inside the block survive.
        start = number  # 1-based line of the key; the block starts below it
        end = self.rows[self.pos][0] - 1 if self.pos < len(self.rows) else len(self.raw)
        for raw in self.raw[start:end]:
            body = raw.rstrip("\r")
            if not body.strip():
                lines.append("")
                continue
            here = len(body) - len(body.lstrip(" "))
            if block_indent is None:
                block_indent = here
            if here < block_indent:
                raise YamlError(number, "a line in this | block is indented less than its first line")
            lines.append(body[block_indent:])
        while lines and lines[-1] == "":
            lines.pop()
        if not lines:
            raise YamlError(number, "this | block is empty")
        text = "\n".join(lines)
        return text if strip else text + "\n"

    def inline(self, text, number, indent, path):
        """A value written on the key's own line: a scalar or a flow collection."""
        self.positions[path] = number
        if text[0] in "[{":
            # Gather continuation lines until the brackets balance.
            joined, line_of = text, [number] * len(text)
            while not _balanced(joined, number):
                if self.pos >= len(self.rows):
                    raise YamlError(number, "a %s opened here is never closed" % ("[" if text[0] == "[" else "{"))
                next_number, _, _ = self.rows[self.pos]
                more = self.content(self.pos)
                joined += "\n" + more
                line_of += [next_number] * (len(more) + 1)
                self.pos += 1
            flow = _Flow(joined, line_of, path, self.positions)
            value = flow.value(path)
            flow.skip()
            if flow.i < len(joined):
                raise YamlError(flow.line(), "unexpected text after the closing bracket")
            return value
        if text[0] in "'\"":
            value, end = _scan_quoted(text, 0, number)
            if text[end:].strip():
                raise YamlError(number, "unexpected text after the quoted value")
            self._no_continuation(indent, number)
            return value
        if _find_colon(text, number) >= 0:
            raise YamlError(number, "a value contains ': '; put the value in quotes "
                                    "(or start a nested mapping on the next line)")
        value = _plain(text, number)
        self._no_continuation(indent, number)
        return value

    def _no_continuation(self, indent, number):
        if self.pos < len(self.rows) and self.rows[self.pos][1] > indent:
            next_text = self.content(self.pos)
            if not (next_text.startswith("- ") or _find_colon(next_text, self.rows[self.pos][0]) >= 0):
                raise YamlError(self.rows[self.pos][0],
                                "this line continues the value above it; YAML here needs the whole "
                                "value on one line, or a | block")


def _balanced(text, line):
    depth = 0
    i = 0
    while i < len(text):
        ch = text[i]
        if ch in "'\"":
            try:
                _, i = _scan_quoted(text, i, line)
            except YamlError:
                return False
            continue
        if ch in "[{":
            depth += 1
        elif ch in "]}":
            depth -= 1
            if depth == 0:
                return True
        i += 1
    return depth <= 0


def load(text):
    """Parse `text`. Returns (value, positions); raises YamlError."""
    if text.startswith("\ufeff"):
        text = text[1:]
    block = _Block(text)
    value = block.parse()
    return value, block.positions


def loads(text):
    """Parse `text` and return the value only."""
    return load(text)[0]


# --- the writer -----------------------------------------------------------
#
# Used only by yamledit.py when ruamel.yaml is not importable, and by the tests.
# It emits block style and the subset above, so `load(dump(x)) == x`.

_NEEDS_QUOTES = re.compile(r"^[-?:,\[\]{}#&*!|>'\"%@`]|: |\s#|^\s|\s$|:$")


def _scalar(value):
    if value is None:
        return "null"
    if value is True:
        return "true"
    if value is False:
        return "false"
    if isinstance(value, (int, float)):
        return repr(value)
    text = str(value)
    if (not text or _NEEDS_QUOTES.search(text) or "\n" in text or "\t" in text
            or not isinstance(_plain_or_none(text), str)):
        return '"%s"' % text.replace("\\", "\\\\").replace('"', '\\"').replace("\n", "\\n").replace("\t", "\\t")
    return text


def _plain_or_none(text):
    try:
        return _plain(text, 0)
    except YamlError:
        return None


def dump(value):
    """`value` as text in the subset this module reads."""
    lines = []
    _emit(value, 0, lines)
    return "\n".join(lines) + "\n"


def _emit(value, indent, lines):
    pad = " " * indent
    if isinstance(value, dict):
        if not value:
            lines.append(pad + "{}")
            return
        for key, item in value.items():
            head = pad + _scalar(str(key)) + ":"
            if isinstance(item, (dict, list)) and item:
                lines.append(head)
                _emit(item, indent + 2, lines)
            elif isinstance(item, dict):
                lines.append(head + " {}")
            elif isinstance(item, list):
                lines.append(head + " []")
            else:
                lines.append(head + " " + _scalar(item))
        return
    if isinstance(value, list):
        if not value:
            lines.append(pad + "[]")
            return
        for item in value:
            if isinstance(item, (dict, list)) and item:
                nested = []
                _emit(item, indent + 2, nested)
                nested[0] = pad + "- " + nested[0][indent + 2:]
                lines.extend(nested)
            elif isinstance(item, dict):
                lines.append(pad + "- {}")
            elif isinstance(item, list):
                lines.append(pad + "- []")
            else:
                lines.append(pad + "- " + _scalar(item))
        return
    lines.append(pad + _scalar(value))


def main(argv):
    """`yamlite.py <file>`: print the file as JSON, or the error and exit 1."""
    import json
    if len(argv) != 2:
        sys.stderr.write("usage: yamlite.py <file>\n")
        return 2
    try:
        with open(argv[1], encoding="utf-8") as handle:
            value = loads(handle.read())
    except OSError as error:
        sys.stderr.write("%s: %s\n" % (argv[1], error.strerror))
        return 1
    except YamlError as error:
        sys.stderr.write("%s:%d: %s\n" % (argv[1], error.line, error.message))
        return 1
    print(json.dumps(value, indent=2, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
