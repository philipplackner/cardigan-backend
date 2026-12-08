#!/bin/sh
# The verification half of the commit gate (ADR 0038): the `gates.commit` steps
# of .prism/prism.yml, run on the files the commit will hold (lib/gate.py `run
# commit`, which predicts them with lib/commit_predict.py). Exit 0 = allow,
# exit 2 = deny with the reason on stderr.
#
# Usage: sh commit-verify.sh '<verdict>' [--deadline <epoch>]
#
# <verdict> is the rest of push_detect.py's `commit ...` line: `verify <json>`,
# `skip <reason>` or `refuse <reason>`. It is handed to the engine whole, even a
# refusal, because only the engine knows whether gates.commit has steps; a
# repository without them must see no commit gate at all, refusals included.
#
# The same split as push-gate.sh / push-verify.sh: push-gate.sh reads the event
# and classifies the command, and this answers "does this commit pass". It
# takes a verdict, not an event, so `./prism run commit` and the test suite
# reach it with nothing on stdin.
set -u

HOOK_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
# shellcheck disable=SC1091
. "$HOOK_DIR/lib/affected.sh"

verdict="${1:-}"
shift 2>/dev/null || true
deadline=""
if [ "${1:-}" = "--deadline" ]; then
    deadline="${2:-}"
fi

if [ -z "$verdict" ]; then
    printf 'COMMIT DENIED — commit-verify.sh was not given the classified commit.\n\n' >&2
    printf 'This commit was NOT verified. Fix the caller, then commit again.\n' >&2
    exit 2
fi

prism_require_root
root_status=$?
if [ "$root_status" -eq 1 ]; then
    printf 'COMMIT DENIED — no usable repository root.\n\n' >&2
    printf 'PRISM_ROOT resolved to [%s], which is not a git work tree, so nothing\n' "$PRISM_ROOT" >&2
    printf 'could be verified. It denies rather than allowing an unverified commit.\n' >&2
    exit 2
fi
if [ "$root_status" -eq 2 ]; then
    printf 'COMMIT DENIED — the hook and the tree it would verify disagree.\n\n' >&2
    printf '  hook implies : %s\n' "$(dirname "$(dirname "$HOOK_DIR")")" >&2
    printf '  tree resolved: %s\n\n' "$PRISM_ROOT" >&2
    printf 'Verifying an unrelated checkout is worse than not verifying, because it\n' >&2
    printf 'reports success. Commit from the right checkout, or set PRISM_ROOT.\n' >&2
    exit 2
fi

set -- run commit --root "$PRISM_ROOT" --classified -
if [ -n "$deadline" ]; then
    set -- "$@" --deadline "$deadline"
fi

report=$(printf '%s' "$verdict" | "$PRISM_PY" "$PRISM_LIB_DIR/gate.py" "$@")
gate_status=$?
case "$gate_status" in
    0|4)
        if [ -n "$report" ]; then
            prism_report "$report"
        fi
        exit 0
        ;;
    2|3)
        # gate.py wrote the reason to stderr: the refusal, the failing step with
        # its output, or why nothing could be verified (the deadline included).
        exit 2
        ;;
    *)
        printf 'COMMIT DENIED — lib/gate.py exited %s with %s.\n' "$gate_status" "$PRISM_PY" >&2
        printf 'Nothing was verified. Fix Python or the PRISM engine, then commit again.\n' >&2
        exit 2
        ;;
esac
