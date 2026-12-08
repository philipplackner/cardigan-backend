#!/usr/bin/env python3
"""Protected files: what the agent must ask before changing, per harness.

    permissions.py rules --root <repo> [--harness <name>]   the fragment to merge, or why there is none
    permissions.py check-bash --root <repo>                  stdin: a Claude Code PreToolUse(Bash) event

WHAT IS PROTECTED. Every pattern in `protect:` (prism.yml itself is always one:
it says what blocks), plus every step's `baseline.files`: re-recording or
editing a baseline hides findings exactly as editing the config does.

ONLY CLAUDE CODE GETS PROTECTION (owner's decision, 2026-10-16, superseding
ADR 0011's "every harness" from measurement). Claude Code is the one harness
with a per-path ASK rule: `permissions.ask: ["Edit(<pattern>)"]` in
.claude/settings.json. Measured on Claude Code 2.1.301:

  * `Edit(...)` covers the Edit AND Write tools. `Write(...)` and
    `MultiEdit(...)` path rules are not consulted at all (a startup warning
    says so), so this file never writes them.
  * `/x` is relative to the project root (the settings file's source), bare
    `x` matches at any depth, `**` is supported. PRISM's patterns are
    root-relative, so each is anchored with `/` unless it starts with `**/`.
  * deny > ask > allow, and ask still applies under bypassPermissions (in
    `-p` mode it becomes a deny).

Every other harness gets NOTHING written, and `render` says why in one
sentence that the doctor (D17) repeats: protection that is not there must be
reported as absent, never implied.

SHELL WRITES ARE NOT EDITS. `sed -i`, `echo >`, `tee` reach the file without
the Edit tool, so ask rules never see them. A PreToolUse hook on Bash that
answers `permissionDecision: "ask"` IS honoured, and `check-bash` is that
hook's brain (protect-gate.sh is its body). It is best effort and leans toward
asking: it reads the command's words, not its effects, so a script that
COMPUTES a path (`python tool.py`, `xargs rm`, `find -delete`) cannot be
caught. The doctor says so.

`check-bash` ALWAYS EXITS 0 and prints nothing when it cannot decide. It runs
before every shell command the agent issues; a broken check that blocked would
stop `ls`. The ask is an extra question, never a gate: the push gate is the
line that holds.
"""
import argparse
import copy
import glob as glob_lib
import json
import os
import posixpath
import re
import shlex
import sys

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import modules as modules_lib  # noqa: E402

CONFIG_PATH = ".prism/prism.yml"

# Why there is no protection on each other harness. One sentence each, from the
# 2026-10-16 measurements; the doctor prints them verbatim.
NO_PROTECTION = {
    "cursor": "Cursor's permission rules can only deny a path, never ask before an edit, "
              "so a rule would block even the changes you approve.",
    "codex": "Codex can protect paths only through its sandbox, which takes exact paths rather "
             "than patterns and would replace the sandbox settings you chose.",
    "copilot": "Copilot reads repository hooks only in trusted folders, and its hooks are tier 2: "
               "they were not observed to fire.",
    "antigravity": "Antigravity reads no permission rules from the repository.",
}


# --- what is protected ----------------------------------------------------------

def _as_list(value):
    if value is None:
        return []
    return [value] if isinstance(value, str) else [v for v in value if isinstance(v, str)]


def baseline_patterns(config):
    """Every step's baseline.files pattern, deduped, in order."""
    out = []
    for step in config.steps():
        base = step.baseline if isinstance(step.baseline, dict) else {}
        for pattern in _as_list(base.get("files")):
            if pattern not in out:
                out.append(pattern)
    return out


def patterns(config):
    """protect: (always with prism.yml) then every baseline.files pattern; deduped, in order."""
    out = []
    for pattern in _as_list(getattr(config, "protect", None)) + [CONFIG_PATH] + baseline_patterns(config):
        if pattern not in out:
            out.append(pattern)
    return out


def expand_braces(pattern):
    """`a/{b,c}.x` -> [`a/b.x`, `a/c.x`], nested sets included; no braces -> [pattern]."""
    depth = 0
    start = None
    for i, ch in enumerate(pattern):
        if ch == "{":
            if depth == 0:
                start = i
            depth += 1
        elif ch == "}" and depth:
            depth -= 1
            if depth == 0:
                body = pattern[start + 1:i]
                options, level, last = [], 0, 0
                for j, c in enumerate(body):
                    if c == "{":
                        level += 1
                    elif c == "}":
                        level -= 1
                    elif c == "," and level == 0:
                        options.append(body[last:j])
                        last = j + 1
                options.append(body[last:])
                if len(options) == 1:
                    # `{x}` is not a set; keep it literal and look past it.
                    rest = expand_braces(pattern[i + 1:])
                    return [pattern[:i + 1] + r for r in rest]
                head, tail = pattern[:start], pattern[i + 1:]
                out = []
                for option in options:
                    for expanded in expand_braces(head + option + tail):
                        if expanded not in out:
                            out.append(expanded)
                return out
    return [pattern]


def _clean(pattern):
    pattern = pattern.replace("\\", "/")
    while pattern.startswith("./"):
        pattern = pattern[2:]
    return pattern


def claude_rules(pattern_list):
    """PRISM patterns -> Claude Code `Edit(...)` rules anchored at the project root. Sorted, unique."""
    rules = set()
    for pattern in pattern_list:
        for one in expand_braces(_clean(pattern)):
            if not one:
                continue
            if one.startswith("**/") or one.startswith("/"):
                rules.add("Edit(%s)" % one)
            else:
                rules.add("Edit(/%s)" % one)
    return sorted(rules)


def merge_claude(settings, rules):
    """A new settings dict whose permissions.ask holds every rule. Nothing is removed or reordered."""
    merged = copy.deepcopy(settings) if isinstance(settings, dict) else {}
    permissions = merged.get("permissions")
    if permissions is None:
        permissions = merged["permissions"] = {}
    if not isinstance(permissions, dict):
        raise ValueError("`permissions` in the settings is not an object; refusing to replace it")
    ask = permissions.get("ask")
    if ask is None:
        ask = permissions["ask"] = []
    if not isinstance(ask, list):
        raise ValueError("`permissions.ask` in the settings is not a list; refusing to replace it")
    for rule in rules:
        if rule not in ask:
            ask.append(rule)
    return merged


def render(harness, config):
    """(fragment, None) for claude-code; (None, reason) for every other harness."""
    if harness == "claude-code":
        return {"permissions": {"ask": claude_rules(patterns(config))}}, None
    if harness in NO_PROTECTION:
        return None, NO_PROTECTION[harness]
    return None, "'%s' is not a harness PRISM knows, so nothing protects these files there." % harness


# --- shell commands -------------------------------------------------------------

SEPARATORS = frozenset((";", "&&", "||", "|", "&", "(", ")", ";;", "\n", "|&"))
WRITE_REDIRECTS = frozenset((">", ">>", ">|", "&>", "&>>", "1>", "2>"))
PREFIXES = frozenset(("sudo", "env", "command", "exec", "nohup", "time", "nice", "doas", "builtin",
                      "then", "else", "do", "!", "{", "if", "while", "until", "elif"))
# Any operand of these is written (or removed, or has its mode changed).
WRITES_EVERY_OPERAND = frozenset(("tee", "rm", "unlink", "truncate", "shred", "chmod", "chown", "chgrp",
                                  "touch", "mv", "vi", "vim", "nvim", "nano", "emacs", "ed", "ex", "patch",
                                  "rmdir"))
# The last operand (or -t DIR) is written; the others are only read.
WRITES_DESTINATION = frozenset(("cp", "install", "ln", "rsync"))
# In-place with -i (any short cluster holding i) or --in-place / --inplace.
IN_PLACE = frozenset(("sed", "gsed", "perl", "ruby", "yq"))
# Interpreters whose -c / -e code is searched for a protected path.
INLINE_CODE = frozenset(("python", "python3", "python2", "py", "node", "perl", "ruby", "deno", "bun",
                         "php", "osascript"))
SHELLS = frozenset(("sh", "bash", "zsh", "dash", "ksh", "fish"))
GIT_WRITES = frozenset(("checkout", "restore", "rm", "mv", "apply"))
GIT_OPTS_WITH_VALUE = frozenset(("-C", "-c", "--git-dir", "--work-tree", "--namespace"))
# `./prism baseline` re-records every baseline: the verbs that only read or shrink.
PRISM_BASELINE_SAFE = frozenset(("count", "group", "list", "drop"))
ASSIGNMENT = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*=")
PATHLIKE = re.compile(r"[A-Za-z0-9_.*?/\\\[\]-]+")
ROOT_VARS = ("$CLAUDE_PROJECT_DIR/", "${CLAUDE_PROJECT_DIR}/", "$PWD/", "${PWD}/")
WALK_LIMIT = 5000


def _tokens(command):
    """Shell words, with operators as separate tokens and newlines kept as separators."""
    try:
        lexer = shlex.shlex(command, posix=True, punctuation_chars=True)
        lexer.whitespace = " \t\r"
        lexer.whitespace_split = False
        lexer.commenters = "#"
        return list(lexer)
    except ValueError:
        # Unbalanced quotes. Split crudely rather than give up: asking on a
        # mangled word is better than allowing on no words.
        spaced = re.sub(r"(>>|>\||&>|&&|\|\||[;|&()<>\n])", r" \1 ", command)
        return [word.strip("'\"") for word in spaced.split(" ") if word.strip()]


def _segments(tokens):
    segment = []
    for token in tokens:
        if token in SEPARATORS:
            if segment:
                yield segment
            segment = []
        else:
            segment.append(token)
    if segment:
        yield segment


class _Matcher:
    """Answers "is this word a protected path", relative to where the command runs."""

    def __init__(self, pattern_list, root, base, outside=False):
        self.patterns = []
        for pattern in pattern_list:
            for one in expand_braces(_clean(pattern)):
                if one not in self.patterns:
                    self.patterns.append(one)
        self.root = root
        self.base = base
        # The shell runs outside the repository: a relative word names a file
        # somewhere else. Absolute words pointing back in are still checked.
        self.outside = outside
        self.baselines = []

    def normalise(self, word):
        if not word or word.startswith("-"):
            return None
        word = word.replace("\\", "/")
        for prefix in ROOT_VARS:
            if word.startswith(prefix):
                word = "/" + word[len(prefix):]
                word = word if self.root is None else self.root.rstrip("/") + word
                break
        if word.startswith("~"):
            return None
        if posixpath.isabs(word) or re.match(r"^[A-Za-z]:/", word):
            if not self.root:
                return None
            root = self.root.replace("\\", "/").rstrip("/")
            if word != root and not word.startswith(root + "/"):
                return None
            word = word[len(root) + 1:]
        elif self.outside:
            return None
        else:
            word = posixpath.join(self.base, word) if self.base else word
        word = posixpath.normpath(word)
        if word in (".", ""):
            return "."
        if word.startswith("../") or word == "..":
            return None
        return word

    def matches(self, relative):
        return any(modules_lib.glob_regex(p).match(relative) for p in self.patterns)

    def literal_prefix_under(self, directory):
        """A pattern whose fixed leading part lies inside `directory`."""
        for pattern in self.patterns:
            fixed = re.split(r"[*?\[{]", pattern, maxsplit=1)[0]
            if directory == "." or fixed.startswith(directory.rstrip("/") + "/"):
                if directory == "." and not fixed:
                    continue
                return pattern
        return None

    def hit(self, word, recursive=False):
        """The protected path `word` names (or holds, for a directory), else None."""
        relative = self.normalise(word)
        if relative is None:
            return None
        if re.search(r"[*?\[]", relative) and self.root:
            # A glob the shell will expand: name the real file it reaches.
            for found in sorted(glob_lib.glob(os.path.join(self.root, relative)))[:WALK_LIMIT]:
                rel = os.path.relpath(found, self.root).replace(os.sep, "/")
                if self.matches(rel):
                    return rel
        if relative != "." and self.matches(relative):
            return relative
        if recursive or relative == ".":
            return self.inside(relative)
        return None

    def inside(self, directory):
        """A protected file under `directory`, by walking it if it exists, else by the patterns' text."""
        if self.root:
            top = os.path.join(self.root, directory)
            if os.path.isdir(top):
                seen = 0
                for current, dirs, files in os.walk(top):
                    dirs[:] = [d for d in dirs if d != ".git"]
                    for name in files:
                        seen += 1
                        if seen > WALK_LIMIT:
                            # Too big to walk on every command: fall back to
                            # what the patterns themselves say lies under it.
                            return self.literal_prefix_under(directory)
                        rel = os.path.relpath(os.path.join(current, name), self.root).replace(os.sep, "/")
                        if self.matches(rel):
                            return rel
                return None
        return self.literal_prefix_under(directory)

    def mentioned(self, text):
        """A protected path written anywhere inside a code string."""
        for candidate in PATHLIKE.findall(text or ""):
            found = self.hit(candidate)
            if found:
                return found
        return None


def _operands(words):
    """Non-option words. `--` ends options."""
    out, options_done = [], False
    for word in words:
        if not options_done and word == "--":
            options_done = True
            continue
        if not options_done and word.startswith("-") and word != "-":
            continue
        out.append(word)
    return out


def _short_cluster_has(word, letter):
    return word.startswith("-") and not word.startswith("--") and letter in word[1:].split("=")[0]


def _in_place(program, args):
    for word in args:
        if word in ("--in-place", "--inplace") or word.startswith("--in-place=") or word.startswith("--inplace="):
            return True
        if program == "yq" and word == "-i":
            return True
        if program != "yq" and _short_cluster_has(word, "i"):
            return True
    return False


def _redirect_targets(segment):
    """(segment without redirections, [targets written by > / >>])."""
    words, targets, i = [], [], 0
    while i < len(segment):
        token = segment[i]
        if token in WRITE_REDIRECTS or token in (">&", "<&", "<", "<<", "<<<", "<>"):
            # `2>file` lexes as `2`, `>`, `file`: the fd number is not an operand.
            if words and words[-1].isdigit() and i > 0 and segment[i - 1] == words[-1]:
                words.pop()
        if token in WRITE_REDIRECTS:
            if i + 1 < len(segment):
                targets.append(segment[i + 1])
            i += 2
            continue
        if token in ("<", "<<", "<<<", ">&", "<&", "<>"):
            i += 2
            continue
        words.append(token)
        i += 1
    return words, targets


def _strip_prefix(words):
    i = 0
    while i < len(words):
        word = words[i]
        if ASSIGNMENT.match(word):
            i += 1
            continue
        if word in PREFIXES:
            i += 1
            # `env -i`, `nice -n 5`, `sudo -u x`: skip their options too.
            while i < len(words) and words[i].startswith("-"):
                i += 1
            continue
        break
    return words[i:]


def _segment_hit(segment, matcher, depth):
    words, redirects = _redirect_targets(segment)
    for target in redirects:
        found = matcher.hit(target)
        if found:
            return found
    words = _strip_prefix(words)
    if not words:
        return None
    program = posixpath.basename(words[0].replace("\\", "/"))
    args = words[1:]

    if program == "cd":
        return None
    if program in SHELLS or program == "eval":
        code = None
        if program == "eval":
            code = " ".join(args)
        else:
            for k, word in enumerate(args):
                if _short_cluster_has(word, "c") and k + 1 < len(args):
                    code = args[k + 1]
                    break
        if code is not None and depth < 3:
            return _command_hit(code, matcher, depth + 1)
        return None
    if program in IN_PLACE and _in_place(program, args):
        for word in _operands(args):
            found = matcher.hit(word)
            if found:
                return found
    if program in ("awk", "gawk"):
        for k, word in enumerate(args):
            if word == "-i" and k + 1 < len(args) and args[k + 1] == "inplace":
                for operand in _operands(args):
                    found = matcher.hit(operand)
                    if found:
                        return found
    if program in INLINE_CODE:
        for k, word in enumerate(args):
            if (word in ("-c", "-e", "-E", "--eval", "-p") or _short_cluster_has(word, "e")) and k + 1 < len(args):
                found = matcher.mentioned(args[k + 1])
                if found:
                    return found
        return None
    if program in WRITES_EVERY_OPERAND:
        recursive = program in ("rm", "mv", "chmod", "chown", "chgrp", "rmdir")
        for word in _operands(args):
            found = matcher.hit(word, recursive=recursive)
            if found:
                return found
        return None
    if program in WRITES_DESTINATION:
        return _destination_hit(args, matcher)
    if program == "dd":
        for word in args:
            if word.startswith("of="):
                return matcher.hit(word[3:])
        return None
    if program == "git":
        return _git_hit(args, matcher)
    if program == "prism" and args[:1] == ["baseline"]:
        verb = args[1] if len(args) > 1 else ""
        if verb not in PRISM_BASELINE_SAFE and matcher.baselines:
            # Re-recording rewrites every baseline file: name the first pattern.
            return matcher.baselines[0]
    return None


def _destination_hit(args, matcher):
    target_dir = None
    for k, word in enumerate(args):
        if word in ("-t", "--target-directory") and k + 1 < len(args):
            target_dir = args[k + 1]
        elif word.startswith("--target-directory="):
            target_dir = word.split("=", 1)[1]
    operands = _operands(args)
    if target_dir is not None:
        sources, destination = [w for w in operands if w != target_dir], target_dir
    else:
        if len(operands) < 2:
            return None
        sources, destination = operands[:-1], operands[-1]
    found = matcher.hit(destination)
    if found:
        return found
    relative = matcher.normalise(destination)
    is_dir = destination.endswith("/") or target_dir is not None or (
        relative is not None and matcher.root and os.path.isdir(os.path.join(matcher.root, relative)))
    if is_dir and relative is not None:
        for source in sources:
            joined = posixpath.normpath(posixpath.join(relative, posixpath.basename(source.rstrip("/"))))
            if matcher.matches(joined):
                return joined
    return None


def _git_hit(args, matcher):
    i = 0
    while i < len(args) and args[i].startswith("-"):
        i += 2 if args[i] in GIT_OPTS_WITH_VALUE else 1
    if i >= len(args):
        return None
    sub, rest = args[i], args[i + 1:]
    if sub not in GIT_WRITES:
        return None
    for word in _operands(rest):
        found = matcher.hit(word, recursive=sub != "apply")
        if found:
            return found
    return None


def _command_hit(command, matcher, depth=0):
    base = matcher.base
    try:
        for segment in _segments(_tokens(command)):
            words = _strip_prefix(_redirect_targets(segment)[0])
            if words and posixpath.basename(words[0]) == "cd":
                target = words[1] if len(words) > 1 else ""
                moved = matcher.normalise(target) if target and target != "-" else None
                matcher.base = "" if moved in (None, ".") else moved
                continue
            found = _segment_hit(segment, matcher, depth)
            if found:
                return found
        return None
    finally:
        matcher.base = base


def bash_writes_protected(command, pattern_list, root=None, cwd=None, baselines=None):
    """The first protected path `command` would write, or None. Best effort; leans toward asking.

    `root` lets absolute paths, globs and directories be resolved; `cwd` is
    where the shell stands (Claude Code's Bash keeps its directory between
    calls). `baselines` are the patterns `./prism baseline` re-records.
    """
    if not command or not pattern_list:
        return None
    base, outside = "", False
    if root and cwd:
        try:
            relative = os.path.relpath(os.path.abspath(cwd), os.path.abspath(root)).replace(os.sep, "/")
        except ValueError:
            relative = ".."
        if relative == ".." or relative.startswith("../"):
            outside = True
        elif relative != ".":
            base = relative
    matcher = _Matcher(pattern_list, root, base, outside)
    matcher.baselines = list(baselines or [])
    return _command_hit(command, matcher)


# --- the CLI --------------------------------------------------------------------

def _load_patterns(root):
    """(protected, baselines) for this repository; prism.yml alone when it cannot be read."""
    try:
        import config as config_lib
        config = config_lib.load(root=root)
        return patterns(config), baseline_patterns(config)
    except Exception:
        # A broken prism.yml is still prism.yml, and still protected.
        return [CONFIG_PATH], []


def ask_document(path):
    return {
        "hookSpecificOutput": {
            "hookEventName": "PreToolUse",
            "permissionDecision": "ask",
            "permissionDecisionReason": (
                "PRISM: this command writes %s, a protected file (`protect:` and the baselines in "
                ".prism/prism.yml). Changing it changes what PRISM checks. Approve only if you meant to."
                % path),
        }
    }


def cmd_check_bash(root, stream):
    """Print the ask document when the event's command writes a protected path. Never raises."""
    try:
        event = json.loads(stream.read())
        tool_input = event.get("tool_input") if isinstance(event, dict) else None
        command = tool_input.get("command") if isinstance(tool_input, dict) else None
        if not isinstance(command, str) or not command.strip():
            return 0
        cwd = event.get("cwd") if isinstance(event.get("cwd"), str) and event.get("cwd") else None
        protected, baselines = _load_patterns(root)
        found = bash_writes_protected(command, protected, root=root, cwd=cwd, baselines=baselines)
        if found:
            sys.stdout.write(json.dumps(ask_document(found)) + "\n")
    except Exception:
        # Deliberately silent: see the module docstring. Asking is an extra
        # question; a crash here must not become a wall in front of `ls`.
        return 0
    return 0


def cmd_rules(root, harness):
    try:
        import config as config_lib
        config = config_lib.load(root=root)
    except Exception as error:
        sys.stderr.write("permissions: %s\n" % error)
        return 1
    harness = harness or config.harness
    if not harness:
        sys.stdout.write("no harness: nothing asks before protected files are edited.\n")
        return 0
    fragment, reason = render(harness, config)
    if fragment is None:
        sys.stdout.write("%s: no protection is written. %s\n" % (harness, reason))
        return 0
    sys.stdout.write(json.dumps(fragment, indent=2) + "\n")
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = parser.add_subparsers(dest="cmd", required=True)
    rules = sub.add_parser("rules")
    rules.add_argument("--root", default=os.getcwd())
    rules.add_argument("--harness")
    check = sub.add_parser("check-bash")
    check.add_argument("--root", default=os.getcwd())
    args = parser.parse_args(argv)
    root = os.path.abspath(args.root)
    if args.cmd == "rules":
        return cmd_rules(root, args.harness)
    return cmd_check_bash(root, sys.stdin)


if __name__ == "__main__":
    try:
        sys.exit(main())
    except SystemExit as exit_:
        # argparse errors on check-bash must not block either.
        if len(sys.argv) > 1 and sys.argv[1] == "check-bash":
            sys.exit(0)
        raise
