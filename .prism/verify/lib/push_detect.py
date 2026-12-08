#!/usr/bin/env python3
"""Detects a real `git push` invocation inside a Bash tool_input command.

Replaces a line-anchored `grep -E` that had two false-positive holes (see
docs/history/superpowers/specs/2026-08-15-verification-gate-hooks-design.md fix log,
2026-08-16 "FIX 7"):

  1. `grep -E` matches per LINE, so a `^`-anchored pattern matches the start
     of every line of a multi-line command, not just the start of the
     command — so a heredoc body writing documentation could be read as a
     fresh command.
  2. `(` was in the "this starts a new command" delimiter class, so a bare
     parenthesis inside ordinary prose (e.g. a commit message mentioning a
     push) read as a command separator.

This module fixes both by (a) stripping heredoc bodies — they are DATA, not
shell syntax — before looking at anything, and (b) tokenizing what remains
with `shlex` in POSIX mode, so a quoted argument (a commit message, a `-m`
value, an echo argument) becomes ONE token and can never be mistaken for
separate `git` and `push` words.

It also has to recognise "command position" after more than just a
punctuation boundary (`;`, `&`, `|`, `(`, `)`): a command can equally start
right after a shell keyword or a wrapper word — `if git push; then`, `{ git
push; }`, `time git push`, `nohup git push &`, `sudo git push`,
`env git push`, `timeout 5 git push`, `stdbuf -oL git push`.
`_LEADING_KEYWORDS` lists the words this module treats as "the next token
is a fresh command", so `git` immediately after one of them is still
checked.

Two more holes were found and closed by a follow-up review (2026-08-16,
review round after "FIX 7"), both in the direction that matters most for a
gate — a false NEGATIVE, a real push slipping through ungated:

  - `shlex` defaults to treating `#` as a comment starter outside quotes.
    Since a bare newline is swapped for `;` before tokenizing (see
    `_tokenize`), a `#` anywhere — even on an unrelated earlier line, e.g. a
    leading `# deploy the branch` comment — would swallow every token after
    it, including a real `git push` later on. `_tokenize` now sets
    `lexer.commenters = ""` so `#` is just an ordinary character; it is
    still inert inside quotes, same as any other character.
  - An unbalanced quote (e.g. an apostrophe in ordinary prose, `echo it's a
    plan; git push`) makes `_tokenize` unable to tokenize at all. The
    previous version treated that the same as "no push found" — safe for a
    false positive, but wrong for a gate, where a false negative (unverified
    code reaching the remote) is the failure that must not happen. On a
    tokenize failure, `is_push_command` now falls back to `_coarse_scan_gates`,
    a deliberately blunt case-insensitive "does `git` appear before `push`
    on some line" scan that GATES on a hit. Over-gating a malformed command
    is correct; silently allowing one is not.

Deliberately NOT a full shell parser. Known imperfect cases, left as-is
because they are rarer than the holes above and — for these remaining ones
specifically — the fallback direction (fail toward "not a push") is the
safer one to be wrong in for a false positive, not a false negative, because
tokenizing itself still succeeds for them (so the coarse-scan fallback above
does not apply):

  - A herestring (`<<<'...'`) whose quoted body is not a heredoc and is not
    stripped by strip_heredocs; relies on shlex's normal quote handling
    instead, which is usually but not provably correct for it.
  - `git push` written only inside a `$(...)`/backtick command substitution
    is not specially unwrapped, but is still gated as an ordinary word
    sequence (arguably correctly, since it would still execute).

Shell indirection — `sh -c '...'`, `bash -lc '...'`, `eval "..."` — WAS out
of scope and was a one-token bypass of the whole gate. `_unwrapped_shell_
payloads` now hands the payload string back to `is_push_command` (bounded
recursion), which is the right tool for it. Likewise, any unrecognised
dash-led token after `git` is now skipped as a global option rather than
read as the subcommand: `git --git-dir=.git push` and
`git --literal-pathspecs push` used to sail through ungated.
"""
import re
import shlex
import sys

# LF on stdout and stderr whatever the platform -- see lib/config.py for why.
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

# "<<[-]?['\"]?DELIM['\"]?" — the heredoc opener. `-` allows `<<-` (leading
# tabs stripped); a matching quote character, if any, must appear on both
# sides of the delimiter name.
_HEREDOC_RE = re.compile(r"<<-?\s*(['\"]?)([A-Za-z_][A-Za-z0-9_]*)\1")

_GIT_OPTION_WITH_VALUE = {"-C", "-c", "--git-dir", "--work-tree"}
_GIT_OPTION_FLAG = {"--no-pager", "-p", "--paginate"}
# shlex's punctuation_chars mode groups a run of the same punctuation char
# into one token (so `&&` and `||` arrive whole, not as two single-char
# tokens) — a boundary token is any token made up only of these chars.
_BOUNDARY_CHARS = set(";&|()")
_ENV_PREFIX_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*=")
# Words after which the NEXT token is still "a fresh command", exactly like
# right after a boundary token — shell keywords that open a command (`if`,
# `{`, ...) and wrapper commands whose first argument is the command they
# run (`time`, `nohup`, `command`, `exec`, `xargs`, `sudo`, `env`,
# `timeout`, `stdbuf`).
_LEADING_KEYWORDS = {
    "if", "then", "elif", "else", "do", "while", "until", "{", "!",
    "time", "nohup", "command", "exec", "xargs",
    "sudo", "env", "timeout", "stdbuf",
}


def _is_boundary(token):
    return len(token) > 0 and set(token) <= _BOUNDARY_CHARS


def strip_heredocs(text):
    """Removes heredoc bodies from `text`, keeping every other line as-is.

    A heredoc body runs from the line after the opener to (and including)
    the line that is exactly the delimiter, so its content can never be
    mistaken for shell syntax by the tokenizer below.
    """
    lines = text.split("\n")
    kept = []
    index = 0
    while index < len(lines):
        line = lines[index]
        kept.append(line)
        index += 1
        match = _HEREDOC_RE.search(line)
        if not match:
            continue
        delimiter = match.group(2)
        while index < len(lines) and lines[index].strip() != delimiter:
            index += 1
        if index < len(lines):
            index += 1  # skip the terminator line itself
    return "\n".join(kept)


def _tokenize(text):
    """Shell-ish tokens, with quoted arguments collapsed to one token each.

    A bare newline is a command separator exactly like `;` (a multi-line
    Bash tool_input command is just several commands stacked on separate
    lines). It is swapped for a literal `;` before tokenizing so shlex
    treats it as a boundary — safely: shlex only honours punctuation_chars
    outside quotes, so a newline that was actually inside a quoted, multi-
    line argument stays inert once swapped, exactly as a literal `;` there
    would.

    Returns None when the text has unbalanced quotes and cannot be
    tokenized — callers must NOT treat that as "no push found" (see
    _coarse_scan_gates and its call site in is_push_command).
    """
    return _tokenize_with(text, escape="\\")


def _tokenize_windows(text):
    """The same tokenization with backslash escaping turned OFF.

    shlex in posix mode treats `\\` as an escape character, so an UNQUOTED
    Windows path is destroyed before anything can look at it:

        C:\\tools\\git\\cmd\\git.cmd push   ->   ['C:toolsgitcmdgit.cmd', 'push']

    and `C:toolsgitcmdgit.cmd` is not recognisable as git. The push read as "not
    a push" and went ungated.

    Turning escaping off globally is not an option: `git\\ push` -- an escaped
    space -- is a single POSIX token and means something different, and this
    module's 417 lines of tests are written against the POSIX reading. So this is
    a SECOND pass, and is_push_command takes the union. A union can only ever
    classify MORE commands as pushes, which is the safe direction for the one
    module whose stated failure mode is a push slipping through.
    """
    return _tokenize_with(text, escape="")


def _tokenize_with(text, escape):
    lexer = shlex.shlex(text.replace("\n", ";"), posix=True, punctuation_chars="();&|")
    lexer.whitespace_split = True
    lexer.escape = escape
    # shlex defaults to treating "#" as a comment starter outside quotes.
    # With every newline already collapsed to ";" above, an UNRELATED "#"
    # anywhere earlier in the command — a leading comment line is ordinary
    # multi-line shell — would silently swallow every token after it,
    # including a real `git push` later on. Disabling comments entirely is
    # safe: a "#" inside quotes was already inert, and outside quotes it is
    # just an ordinary word character to every command this hook cares about.
    lexer.commenters = ""
    try:
        return list(lexer)
    except ValueError:
        return None


_COARSE_GIT_PUSH_RE = re.compile(r"\bgit\b.*\bpush\b", re.IGNORECASE)


def _coarse_scan_gates(text):
    """Best-effort fallback used ONLY when _tokenize returns None.

    Deliberately blunt: a case-insensitive "git appears before push on the
    same line" scan, with no understanding of quoting, options, or command
    position at all. That is the correct trade for this call site — the
    input already defeated real tokenizing (e.g. an unbalanced quote from
    an apostrophe in prose), so precision is not available here, and for a
    push gate the failure that must never happen is a false negative. A
    false positive just means an unrelated command gets (harmlessly)
    treated as a push and run through the real verification gates.
    """
    return any(_COARSE_GIT_PUSH_RE.search(line) for line in text.split("\n"))


_LINE_CONTINUATION_RE = re.compile(r"\\\n")


_WINDOWS_EXECUTABLE_SUFFIXES = (".exe", ".cmd", ".bat", ".com")


def _program_name(token):
    """The command a token runs, reduced to a bare comparable name.

    Three things this normalises, all of which were false NEGATIVES -- a real
    push read as "not a push" and sent ungated, which line 33 of this module
    calls the one failure mode that must never happen:

      git.exe push                                    the ordinary Windows name
      & "C:\\Program Files\\Git\\bin\\git.exe" push     PowerShell call operator
      C:\\tools\\git\\cmd\\git.cmd push                  a shim on PATH

    The previous test was `program != "git" and not program.endswith("/git")`,
    so a path-qualified git was understood but only with a FORWARD slash, and
    the `.exe` the executable is actually called was never considered at all.

    Lowercased because Windows paths are case-insensitive, so `GIT.EXE` is a
    valid spelling of the same program. On POSIX that makes a file named `GIT`
    match too -- which errs toward treating more commands as pushes, and this is
    the one module where that is the safe direction.
    """
    name = token.replace("\\", "/").rsplit("/", 1)[-1].lower()
    for suffix in _WINDOWS_EXECUTABLE_SUFFIXES:
        if name.endswith(suffix):
            return name[: -len(suffix)]
    return name


def _is_git_push_at(tokens, index):
    """True when tokens[index] is `git` (however it is spelled or qualified)
    and the next non-global-option word is `push`."""
    return _git_subcommand(tokens, index) == "push"


def _git_subcommand(tokens, index):
    """The subcommand when tokens[index] is git, past its global options; else None."""
    if _program_name(tokens[index]) != "git":
        return None
    cursor = index + 1
    while cursor < len(tokens):
        word = tokens[cursor]
        if word in _GIT_OPTION_WITH_VALUE:
            cursor += 2
        elif word in _GIT_OPTION_FLAG or word.startswith("-"):
            # Any other dash-led token is a global option this module does
            # not know by name. Skipping it is the safe reading: treating it
            # as the subcommand made `git --git-dir=.git push`,
            # `git --literal-pathspecs push` and every future git option read
            # as "not a push" and sail through ungated.
            cursor += 1
        else:
            break
    return tokens[cursor] if cursor < len(tokens) else None


# What may run before a push in the same command line. The hook runs once,
# before the whole line, so anything earlier that writes a file changes what
# is pushed after the gate looked: `sed -i ... && git push`, `make fmt && git
# push`, `./prism coverage . && git push`. A commit is fine: the push gate
# counts uncommitted work, which is exactly what the commit sends.
_SAFE_BEFORE_PUSH = {"cd", "pushd", "popd", "true", ":", "echo", "printf", "pwd", "ls", "sleep"}
_SAFE_GIT_BEFORE_PUSH = {"add", "commit", "status", "log", "diff", "show", "branch", "fetch",
                         "rev-parse", "remote", "tag"}
_REDIRECT_RE = re.compile(r"^\d*(>|&>)")


def _commands(tokens):
    """The token list split at boundary tokens, each command without its env
    prefixes and leading keywords."""
    commands, words = [], []
    for token in tokens + [";"]:
        if _is_boundary(token):
            if words:
                commands.append(words)
            words = []
        elif words or not (_ENV_PREFIX_RE.match(token) or token in _LEADING_KEYWORDS):
            words.append(token)
    return commands


def _writer_before_push(tokens, _depth=0):
    """The first command before the push that may write a file, or None."""
    for words in _commands(tokens):
        if _is_git_push_at(words, 0):
            return None
        if _depth < 3:
            for payload in _unwrapped_shell_payloads(words):
                if is_push_command(payload):
                    inner = _tokenize(strip_heredocs(_LINE_CONTINUATION_RE.sub(" ", payload)))
                    return _writer_before_push(inner, _depth + 1) if inner is not None else None
        if any(_REDIRECT_RE.match(word) for word in words):
            return " ".join(words)
        program = _program_name(words[0])
        if program in _SAFE_BEFORE_PUSH:
            continue
        if program == "git" and _git_subcommand(words, 0) in _SAFE_GIT_BEFORE_PUSH:
            continue
        return " ".join(words)
    return None


_SHELL_WRAPPERS = {"sh", "bash", "zsh", "dash", "ksh",
                   # The Windows three. An agent running on Windows can hand a
                   # command to any of these the same way it hands one to `sh
                   # -c`, and the outer tokenization then sees one opaque string.
                   "powershell", "pwsh", "cmd"}

# cmd.exe takes /c and /k rather than -c. Skipped only for cmd, because on a
# POSIX shell a payload may legitimately BEGIN with a slash -- `sh -c /tmp/x.sh`
# -- and skipping those would lose the payload this function exists to find.
_SLASH_SWITCH_WRAPPERS = {"cmd"}


def _unwrapped_shell_payloads(tokens):
    """Command strings handed to `sh -c`, `bash -lc`, `eval`, and friends.

    The push is one level of interpretation away in these, so the outer
    tokenization sees `sh`, `-c`, and one opaque string. That read as "not a
    push" and sailed straight through the gate. Rather than try to interpret
    arbitrary shell, this hands the payload back to `is_push_command`, which
    is exactly the right tool for it.
    """
    payloads = []
    for index, token in enumerate(tokens):
        program = _program_name(token)
        if program not in _SHELL_WRAPPERS and program != "eval":
            continue
        if program in _SLASH_SWITCH_WRAPPERS:
            # cmd.exe's /c takes THE REST OF THE LINE, not one word: both
            # `cmd /c "git push"` and `cmd /c git push` run a push, and only the
            # first survives being read as a single token. Joining is what cmd
            # itself does.
            rest = [t for t in tokens[index + 1:] if not t.startswith(("-", "/"))]
            if rest:
                payloads.append(" ".join(rest))
            continue
        for candidate in tokens[index + 1:]:
            if candidate.startswith("-"):
                continue  # -c, -lc, -e ... the payload is the next word
            payloads.append(candidate)
            break
    return payloads


def _scan_for_push(tokens, _depth):
    """One tokenization, scanned. Extracted so both readings share it.

    A single left-to-right scan tracking whether we are in "command position"
    -- true at the start, right after a boundary token, an env-var prefix or a
    leading keyword -- is simpler and more correct than splitting into fixed
    "commands" first, since a keyword can open a fresh command without any
    punctuation boundary at all (`if git push; then ...`). The scan itself is
    _scan_for, shared with the commit gate.
    """
    return _scan_for(tokens, "push", _depth)


def is_push_command(text, _depth=0):
    """True when `text` contains a real, executable `git push` invocation."""
    # A trailing backslash-newline is Bash line continuation — it joins two
    # physical lines into one logical command (e.g. `git \` / `    push`),
    # so it must be collapsed BEFORE a bare newline is treated as a command
    # separator, or a continued `git push` reads as two harmless commands.
    joined = _LINE_CONTINUATION_RE.sub(" ", text)
    stripped = strip_heredocs(joined)
    tokens = _tokenize(stripped)
    if tokens is None:
        return _coarse_scan_gates(stripped)
    if _scan_for_push(tokens, _depth):
        return True

    # Then the escape-free reading, for an unquoted Windows path -- which the
    # POSIX pass above turns into `C:toolsgitcmdgit.cmd` and cannot recognise.
    # Consulted only when it tokenizes DIFFERENTLY, so a POSIX command line
    # reaches this line and stops. It can only ever turn a False into a True.
    windows_tokens = _tokenize_windows(stripped)
    if windows_tokens is not None and windows_tokens != tokens:
        return _scan_for_push(windows_tokens, _depth)
    return False


_SKIP_FLAGS = {"--delete", "-d", "--tags", "--dry-run", "-n"}


def classify(text):
    """"no" | "skip <reason>" | "refuse <reason>" | "verify <src-ref>".

    The gate used to run the full pipeline for anything containing `push`,
    and always verified `@{upstream}..HEAD` regardless of what was actually
    being pushed. So `git push --delete origin old-branch` paid for a full
    instrumentation run, and `git push origin master` from a feature branch
    verified the feature branch's commits rather than master's.
    """
    if not is_push_command(text):
        return "no"

    joined = _LINE_CONTINUATION_RE.sub(" ", text)
    tokens = _tokenize(strip_heredocs(joined))
    if tokens is None:
        return "verify "  # unparseable: verify the current branch, the safe default

    writer = _writer_before_push(tokens)
    if writer is not None:
        return ("refuse `%s` runs before the push in the same command line, so it can change files "
                "after PRISM checked them. Run it first, then run git push as its own command." % writer)

    try:
        start = tokens.index("push")
    except ValueError:
        return "verify "

    positional = []
    for token in tokens[start + 1:]:
        if _is_boundary(token):
            break
        if token in _SKIP_FLAGS:
            return "skip %s ships no new commits from this branch" % token
        if token.startswith("-"):
            continue
        positional.append(token)

    # `git push [remote] [refspec]`. A refspec whose source side is empty is
    # the delete form (`origin :refs/tags/v1`).
    refspec = positional[1] if len(positional) > 1 else ""
    if refspec.startswith(":"):
        return "skip a delete refspec ships no new commits"
    source_ref = refspec.split(":", 1)[0] if refspec else ""
    return "verify %s" % source_ref


# --- commit, and every gate a command needs ----------------------------------
#
# The commit gate rides the same shell hook as push (ADR 0038), so a commit is
# found by the same machinery: heredocs stripped, shlex tokens, command
# position, `sh -c` / `eval` unwrapped, the escape-free Windows reading, and the
# coarse scan when quotes do not balance. Every failure of that machinery errs
# toward "this is a commit", for the reason the module docstring gives for push.

_COARSE_GIT_COMMIT_RE = re.compile(r"\bgit\b.*\bcommit\b", re.IGNORECASE)

# What may run before a commit in the same command line. `git add` is replayed
# by the prediction (lib/commit_predict.py), and reset/rm/mv/restore change only
# what is staged, which the prediction answers by checking every uncommitted
# change. Anything else that may write a file is refused, as before a push.
_SAFE_GIT_BEFORE_COMMIT = {"add", "status", "log", "diff", "show", "branch", "fetch", "push", "ls-files",
                           "rev-parse", "remote", "tag", "reset", "rm", "mv", "restore"}
# A directory change before the commit moves where `git add .` and the commit's
# pathspecs resolve; the prediction reads the repository root, so it falls back.
_MOVES_DIRECTORY = {"cd", "pushd", "popd"}


def _scan_for(tokens, subcommand, _depth):
    """_scan_for_push for any git subcommand: True when one is in command position."""
    if _depth < 3:
        for payload in _unwrapped_shell_payloads(tokens):
            if _has_git_subcommand(payload, subcommand, _depth + 1):
                return True
    at_command_start = True
    for index, token in enumerate(tokens):
        if _is_boundary(token):
            at_command_start = True
            continue
        if not at_command_start:
            continue
        if _ENV_PREFIX_RE.match(token) or token in _LEADING_KEYWORDS:
            continue
        if _git_subcommand(tokens, index) == subcommand:
            return True
        at_command_start = False
    return False


def _has_git_subcommand(text, subcommand, _depth=0):
    """is_push_command for any git subcommand, with the same two readings and fallback."""
    if subcommand == "push":
        return is_push_command(text, _depth)
    stripped = strip_heredocs(_LINE_CONTINUATION_RE.sub(" ", text))
    tokens = _tokenize(stripped)
    if tokens is None:
        return any(_COARSE_GIT_COMMIT_RE.search(line) for line in stripped.split("\n"))
    if _scan_for(tokens, subcommand, _depth):
        return True
    windows_tokens = _tokenize_windows(stripped)
    return windows_tokens is not None and windows_tokens != tokens and _scan_for(windows_tokens, subcommand, _depth)


def is_commit_command(text):
    """True when `text` contains a real, executable `git commit` invocation."""
    return _has_git_subcommand(text, "commit")


def _flat_commands(tokens, _depth=0):
    """_commands with every `sh -c` / `eval` payload expanded in place, so the
    chain reads in the order the shell runs it: `sh -c 'git add a && git
    commit -m x'` is two commands, not one opaque string."""
    flat = []
    for words in _commands(tokens):
        payloads = _unwrapped_shell_payloads(words) if _depth < 3 else []
        inner = [_tokenize(strip_heredocs(_LINE_CONTINUATION_RE.sub(" ", p))) for p in payloads]
        if inner and all(t is not None for t in inner):
            for payload_tokens in inner:
                flat.extend(_flat_commands(payload_tokens, _depth + 1))
        else:
            flat.append(words)
    return flat


def _git_parts(words):
    """(global options, subcommand, arguments) when words[0] is git; else None."""
    if _program_name(words[0]) != "git":
        return None
    cursor = 1
    while cursor < len(words):
        word = words[cursor]
        if word in _GIT_OPTION_WITH_VALUE:
            cursor += 2
        elif word.startswith("-"):
            cursor += 1
        else:
            break
    if cursor >= len(words):
        return None
    return words[1:cursor], words[cursor], words[cursor + 1:]


def _subcommand(words):
    parts = _git_parts(words)
    return parts[1] if parts is not None else None


def _commit_verdict(flat):
    """"commit skip|refuse <reason>" or "commit verify <json>" for the chain's commit.

    The JSON carries what the prediction needs and nothing it would have to
    re-parse: the commit's git options (`-C` moves it), its arguments, and the
    commands before it. `unpredictable` names why the prediction must check
    every uncommitted change instead of computing the commit.
    """
    import json
    commits = [i for i, words in enumerate(flat) if _subcommand(words) == "commit"]
    if not commits:
        # Found by the scan (a keyword form, the Windows reading) but not in the
        # flat chain: still a commit, and nothing is known about what it holds.
        return "commit verify " + json.dumps({"git": [], "args": [], "before": [],
                                              "unpredictable": "the command could not be read as a chain"})
    first = commits[0]
    options, _, args = _git_parts(flat[first])
    if "--dry-run" in args and len(commits) == 1:
        return "commit skip --dry-run creates no commit"
    for words in flat[:first]:
        if any(_REDIRECT_RE.match(word) for word in words):
            return _commit_refusal(words)
        program = _program_name(words[0])
        if program in _SAFE_BEFORE_PUSH:
            continue
        parts = _git_parts(words)
        if parts is not None and parts[1] in _SAFE_GIT_BEFORE_COMMIT:
            continue
        return _commit_refusal(words)
    unpredictable = None
    if len(commits) > 1:
        unpredictable = "more than one commit in one command"
    elif any(_program_name(words[0]) in _MOVES_DIRECTORY for words in flat[:first]):
        unpredictable = "the command changes directory before the commit"
    return "commit verify " + json.dumps({"git": options, "args": args, "before": flat[:first],
                                          "unpredictable": unpredictable})


def _commit_refusal(words):
    return ("commit refuse `%s` runs before the commit in the same command line, so it can change files "
            "after PRISM checked them. Run it first, then run git commit as its own command." % " ".join(words))


def classify_gates(text):
    """Every gate a command needs, one line each, in the order the command runs them.

        commit verify <json> | commit skip <reason> | commit refuse <reason>
        push   verify <ref>  | push   skip <reason> | push   refuse <reason>

    or the single line "no". A command that commits and pushes gets both lines,
    and the shell gate runs them as a pipeline (ADR 0038): the first denial ends
    it. `classify` keeps its push-only answer for the 1.0 shell gate.
    """
    has_commit = is_commit_command(text)
    has_push = is_push_command(text)
    if not has_commit and not has_push:
        return "no"
    verdicts = []
    tokens = _tokenize(strip_heredocs(_LINE_CONTINUATION_RE.sub(" ", text)))
    flat = _flat_commands(tokens) if tokens is not None else None
    if has_commit:
        if flat is None:
            import json
            verdicts.append((0, "commit verify " + json.dumps(
                {"git": [], "args": [], "before": [], "unpredictable": "the command could not be parsed"})))
        else:
            position = next((i for i, w in enumerate(flat) if _subcommand(w) == "commit"), 0)
            verdicts.append((position, _commit_verdict(flat)))
    if has_push:
        position = 1 if flat is None else next(
            (i for i, w in enumerate(flat) if _subcommand(w) == "push"), len(flat))
        verdicts.append((position, "push " + classify(text)))
    # A stable sort keeps commit first when positions tie (a chain neither
    # reading could place), which is the order that checks the most.
    return "\n".join(line for _, line in sorted(verdicts, key=lambda v: v[0]))


def main():
    text = sys.stdin.read()
    if len(sys.argv) > 1 and sys.argv[1] == "classify":
        print(classify(text))
        return 0
    if len(sys.argv) > 1 and sys.argv[1] == "gates":
        print(classify_gates(text))
        return 0
    print("yes" if is_push_command(text) else "no")
    return 0


if __name__ == "__main__":
    sys.exit(main())
