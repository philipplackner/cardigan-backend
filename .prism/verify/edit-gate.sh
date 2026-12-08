#!/bin/sh
# PostToolUse(Edit|Write) hook — the `edit` gate: right after the agent writes
# a file, the `gates.edit` steps of .prism/prism.yml that match it run, `fix`
# first, then `run`. A finding left after the fix interrupts the agent now
# (exit 2), while the file is the one it is looking at.
#
# The edit itself cannot be undone, so this is feedback, not a guard: the turn
# gate will not let the finding through unfixed either way. That is why every
# failure to check here is REPORTED and exits 0 rather than blocking — a gate
# that cannot run must say so, but this one is never the last line.
#
# It ignores posture and baselines (lib/gate.py): both describe findings that
# already existed, and this file was just written.
#
# Replaces 0.8.1's ktlint.sh, which ran one hardcoded tool. Exit 0 = continue.
# Exit 2 = the agent sees stderr and fixes the file.
set -u

HOOK_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
# shellcheck disable=SC1091
. "$HOOK_DIR/lib/affected.sh"

prism_require_root || exit 0

# The edited files, from the event the harness adapter normalised to
# `tool_input.file_path`, or `tool_input.file_paths` when one tool call wrote
# several (a Codex patch). One per line; nothing printed means the event names
# no file (a tool call that wrote nothing), which is not this gate's.
files=$("$PRISM_PY" -c "$PRISM_PY_LF"'
import json, sys
try:
    event = json.load(sys.stdin)
except Exception:
    raise SystemExit(0)
tool_input = event.get("tool_input") if isinstance(event, dict) else None
if not isinstance(tool_input, dict):
    raise SystemExit(0)
paths = tool_input.get("file_paths")
if not isinstance(paths, list):
    paths = [tool_input.get("file_path")]
seen = []
for path in paths:
    if isinstance(path, str) and path and "\n" not in path and path not in seen:
        seen.append(path)
sys.stdout.write("\n".join(seen))
' 2>/dev/null) || exit 0
[ -n "$files" ] || exit 0

SESSION_ROOT=$PRISM_ROOT

# check_file <file> — runs the edit steps for one file. Sets check_status
# (0 clean or not ours, 2 a finding) and check_output (what to print).
check_file() {
    file=$1
    root=$SESSION_ROOT
    check_status=0
    check_output=""
    case "$file" in
        /*) ;;
        *) file="$root/$file" ;;
    esac
    # A deleted or never-written file has nothing to check.
    [ -f "$file" ] || return 0

    # A file in a git WORKTREE of this same repository is checked against that
    # worktree: its prism.yml, its modules, its tools. A file in an unrelated
    # repository is not this session's work and is left alone.
    case "$file" in
        "$root"/*) ;;
        *)
            file_root=$(git -C "$(dirname -- "$file")" rev-parse --show-toplevel 2>/dev/null)
            [ -n "$file_root" ] || return 0
            session_repo=$(git -C "$root" rev-parse --path-format=absolute \
                --git-common-dir 2>/dev/null)
            file_repo=$(git -C "$file_root" rev-parse --path-format=absolute \
                --git-common-dir 2>/dev/null)
            if [ -z "$session_repo" ] || [ "$session_repo" != "$file_repo" ]; then
                return 0
            fi
            root=$(prism_native_path "$file_root")
            ;;
    esac

    failure_file=$(mktemp "${TMPDIR:-/tmp}/prism-edit.XXXXXX")
    "$PRISM_PY" "$PRISM_LIB_DIR/gate.py" run edit --root "$root" --file "$file" \
        2>"$failure_file" >/dev/null
    gate_status=$?
    failure=$(cat "$failure_file" 2>/dev/null)
    rm -f "$failure_file"

    case "$gate_status" in
        0|4) ;;
        2)
            check_status=2
            check_output=$failure
            ;;
        *)
            prism_report "prism-verify: this edit was NOT checked (lib/gate.py exited $gate_status).
$failure
The turn gate still checks it before the turn ends."
            ;;
    esac
}

# Every file is checked, and every finding reported together: the agent fixes
# them in one pass rather than learning of the second only after the first.
status=0
findings=""
newline='
'
old_ifs=$IFS
IFS=$newline
for one in $files; do
    IFS=$old_ifs
    check_file "$one"
    if [ "$check_status" = 2 ]; then
        status=2
        findings="${findings:+$findings$newline$newline}$check_output"
    fi
    IFS=$newline
done
IFS=$old_ifs

if [ "$status" = 2 ]; then
    printf '%s\n' "$findings" >&2
    exit 2
fi
exit 0
