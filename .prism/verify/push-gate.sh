#!/bin/sh
# PreToolUse(Bash) hook — the harness entry point to the push and commit gates.
#
# This half answers one question: which gates does the command in this event
# need -- a `git commit`, a `git push`, both, in which order? Everything that
# follows lives in commit-verify.sh and push-verify.sh, which take a verdict or
# a ref rather than an event and are reachable with nothing on stdin. The
# registration keeps the name `push` (ADR 0038): renaming it would rewrite every
# consumer's settings for no change in behaviour.
#
# Usage: sh push-gate.sh [--deadline <epoch>]   (the event on stdin)
#
# THIS IS THE ONLY CALLER AS OF 0.7.0, and the split is still what keeps the
# verification half honest: it takes a ref, so the test suite drives it with no
# event at all and nothing has to construct a synthetic one.
#
# Through 0.6.3 a git hook was the second caller, and it gated every push from
# the repository rather than only an agent's. See push-verify.sh's header for
# what its removal costs, and on which harnesses it costs everything.
#
# Exit 0 = allow the command. Exit 2 = deny, reason on stderr.
set -u

HOOK_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
# shellcheck disable=SC1091
. "$HOOK_DIR/lib/affected.sh"

input=$(cat)

# The extraction is sentinel-tagged so that "python3 told us this event has
# no command" and "python3 could not run at all" stay distinguishable.
#
# This used to print "" for both and exit 0 on an empty result, which meant a
# broken or missing python3 allowed EVERY push through, ungated and silently
# — the same class of failure the push_detect guard below is written to
# prevent, on the line above it. An interpreter that cannot be asked the
# question must deny, exactly as it does there.
extraction=$(printf '%s' "$input" | "$PRISM_PY" -c "$PRISM_PY_LF"'
import sys, json
try:
    data = json.load(sys.stdin)
    command = data.get("tool_input", {}).get("command", "")
except Exception:
    # Learned by RUNNING python3 successfully: this event is not JSON we
    # understand, so there is no command to gate and allowing is correct.
    print("NOEVENT")
else:
    print("OK" + (command if isinstance(command, str) else ""))
' 2>/dev/null)
extraction_status=$?

if [ "$extraction_status" -ne 0 ] || [ -z "$extraction" ]; then
    printf 'PUSH DENIED — could not read the Bash event.\n\n' >&2
    printf '%s exited %s while extracting tool_input.command, so this hook\n' \
        "$PRISM_PY" "$extraction_status" >&2
    printf 'cannot tell whether the command is a push. It was NOT verified as safe.\n' >&2
    printf 'Fix Python, then retry.\n' >&2
    exit 2
fi

case "$extraction" in
    NOEVENT) exit 0 ;;
    OK*) command_line=${extraction#OK} ;;
    *)
        printf 'PUSH DENIED — event extraction returned unexpected output.\n\n' >&2
        printf 'This command was NOT verified as safe to push.\n' >&2
        exit 2
        ;;
esac

if [ -z "$command_line" ]; then
    exit 0
fi

# Which gates this command needs, in the order it runs them (ADR 0038):
# lib/push_detect.py `gates` prints one line per gate -- `commit ...`,
# `push ...` -- or `no`. It tokenizes the command (stripping heredoc bodies
# first) so a mere mention inside an echo, a commit message, or documentation
# written by a heredoc cannot be mistaken for one; and it accepts git's global
# options (-C, -c, --git-dir, --work-tree, --no-pager, -p) and env-var prefixes
# so those forms cannot slip past ungated. See push_detect.py's docstring for
# the cases this still cannot perfectly resolve.
#
# The exit status is checked separately from the output: if the detector
# itself cannot run (python3 missing or broken, the module raising) that must
# NEVER be read as "nothing to gate" -- an inability to even ask the question
# is denied loudly, not allowed silently.
if ! gates=$(printf '%s' "$command_line" | "$PRISM_PY" "$HOOK_DIR/lib/push_detect.py" gates 2>&1); then
    printf 'PUSH DENIED — push detection could not run.\n\n' >&2
    printf '%s\n' "$gates" >&2
    printf '\nThis command was NOT verified as safe to push. Fix Python or\n' >&2
    printf 'lib/push_detect.py, then retry.\n' >&2
    exit 2
fi
[ "$gates" = "no" ] && exit 0

# The deadline the dispatcher computed under the harness's hook timeout, when it
# passed one: every gate below shares it (ADR 0038, add-commit-gate D7).
deadline=""
if [ "${1:-}" = "--deadline" ]; then
    deadline="${2:-}"
fi

# A PIPELINE: each gate in command order, and the first denial ends it. Not
# `exec`: a commit that passes must hand over to the push after it.
newline='
'
remaining=$gates
while [ -n "$remaining" ]; do
    line=${remaining%%"$newline"*}
    case "$remaining" in
        *"$newline"*) remaining=${remaining#*"$newline"} ;;
        *) remaining="" ;;
    esac
    case "$line" in
        commit\ skip\ *) ;;
        commit\ *)
            if [ -n "$deadline" ]; then
                sh "$HOOK_DIR/commit-verify.sh" "${line#commit }" --deadline "$deadline" || exit 2
            else
                sh "$HOOK_DIR/commit-verify.sh" "${line#commit }" || exit 2
            fi
            ;;
        push\ skip\ *)
            # --delete / --tags / --dry-run / a delete refspec. These ship no new
            # commits from this branch, so an hour of instrumentation would verify
            # nothing relevant to what is actually being sent.
            ;;
        push\ refuse\ *)
            # A command before the push in the same line may write files after this
            # hook has looked (lib/push_detect.py, _writer_before_push).
            printf 'PUSH DENIED — run git push as its own command.\n\n' >&2
            printf '%s\n' "${line#push refuse }" >&2
            exit 2
            ;;
        push\ verify|push\ verify\ *)
            push_ref=${line#push verify}
            push_ref=${push_ref# }
            # The verdict, the exit status and every denial message are the
            # verification half's; nothing is re-interpreted here.
            if [ -n "$deadline" ]; then
                sh "$HOOK_DIR/push-verify.sh" "$push_ref" --deadline "$deadline" || exit 2
            else
                sh "$HOOK_DIR/push-verify.sh" "$push_ref" || exit 2
            fi
            ;;
        *)
            printf 'PUSH DENIED — push detection returned unexpected output: %s\n\n' "$line" >&2
            printf 'This command was NOT verified as safe to push. Fix\n' >&2
            printf 'lib/push_detect.py, then retry.\n' >&2
            exit 2
            ;;
    esac
done
exit 0
