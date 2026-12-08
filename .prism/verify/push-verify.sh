#!/bin/sh
# The verification half of the push gate: the `gates.push` steps of
# .prism/prism.yml, run for everything the push sends and everything it
# reaches (lib/gate.py `run push`). Exit 0 = allow, exit 2 = deny with the
# reason on stderr.
#
# Coverage floors are checked here again from M2, generically, from
# `coverage` in prism.yml. 0.8.1's gate C (a guard against weakened configs) is
# gone by decision: ADR 0011, protected files need permission to edit instead.
#
# Usage: sh push-verify.sh [<source-ref>] [--deadline <epoch>]
#
# --deadline comes from push-gate.sh when the push follows a commit in the same
# command: both gates share the hook's one deadline (ADR 0038).
#
# It takes a ref, not an event. That is the whole point of the split.
#
# All of this used to sit below push-gate.sh's event parser, reachable only by
# feeding a harness's JSON in on stdin. Cutting it out at this seam is what makes
# the verifier independent of any one harness's event shape: the caller answers
# "is this a push, and which ref", and this file answers "does that ref pass".
#
# ONE CALLER, AS OF 0.7.0. Through 0.6.3 there were two — push-gate.sh for a
# harness event, and a git pre-push hook for everything else. The hook ran the
# whole gate on every push from the repository, including one typed by the
# person maintaining it, which this gate was never meant to catch; it exists to
# stop unverified AGENT work reaching a remote. The hook was removed and nothing
# replaced it, so a push a human types runs no gate at all.
#
# What that costs is recorded rather than softened. Per the capability matrix,
# Copilot CLI documents hook timeouts as "always fail-open, even for
# preToolUse" at a 30 second default, and Antigravity defaults to 30 with no
# documented maximum; both ship no hook registration at all. On those two
# harnesses, and on an install with no harness adapter, NOTHING verifies a push
# now. The shipped text for those rows says so, and prism-doctor reports it.
#
# The seam stays valuable with one caller: it is what the test suite drives, and
# it is why this file needs no synthetic event to be exercised.
set -u

HOOK_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
# shellcheck disable=SC1091
. "$HOOK_DIR/lib/affected.sh"

# The ref being sent, when the caller knows it. `git push origin master` from a
# feature branch names the source ref in its refspec; git's own pre-push hook
# reads the same thing off stdin. Empty means HEAD.
push_ref="${1:-}"
deadline=""
if [ "${2:-}" = "--deadline" ]; then
    deadline="${3:-}"
fi

# --- only NOW does the checkout matter ------------------------------------
# This ran FIRST for as long as the hook existed, before the event had even
# been read, so a command the gate had no opinion about — `echo hello` from a
# git worktree — exited 2 along with everything else. A command that is not a
# push never needed a root opinion: the gate only ever wanted to gate pushes.
# Classification stays fail-closed in the caller (an interpreter that cannot be
# asked the question denies), so moving this down widens where the gate works
# without adding anywhere it can be turned off.
prism_require_root
root_status=$?
if [ "$root_status" -eq 1 ]; then
    printf 'PUSH DENIED — no usable repository root.\n\n' >&2
    printf 'PRISM_ROOT resolved to [%s], which is not a git work tree. This\n' \
        "$PRISM_ROOT" >&2
    printf 'hook cannot derive any module, so nothing would be verified. It denies\n' >&2
    printf 'rather than allowing an unverified push in silence.\n' >&2
    exit 2
fi
if [ "$root_status" -eq 2 ]; then
    printf 'PUSH DENIED — the hook and the tree it would verify disagree.\n\n' >&2
    printf 'The hook belongs to a different REPOSITORY than the tree being pushed:\n' >&2
    printf '  hook implies : %s\n' "$(dirname "$(dirname "$HOOK_DIR")")" >&2
    printf '  tree resolved: %s\n\n' "$PRISM_ROOT" >&2
    printf 'A worktree of the SAME repository is fine — same hook code, same\n' >&2
    printf 'project — and is allowed. This is not that: verifying an unrelated\n' >&2
    printf 'checkout is worse than not verifying, because it reports success.\n' >&2
    printf 'Push from the right checkout, or set PRISM_ROOT to the tree you are\n' >&2
    printf 'actually pushing.\n' >&2
    exit 2
fi

# `git push origin master` from a feature branch used to verify the FEATURE
# branch's commits. When the refspec names a source ref, that is what is
# being sent, so that is what gets verified.
if [ -n "$push_ref" ] && [ "$push_ref" != "HEAD" ] && \
        git -C "$PRISM_ROOT" rev-parse --verify --quiet "$push_ref" >/dev/null 2>&1; then
    PRISM_PUSH_HEAD="$push_ref"
else
    PRISM_PUSH_HEAD="HEAD"
fi

# Resolved here, in this shell, rather than left to prism_push_range: every
# caller of that runs it in a command substitution, so a value it resolves is
# thrown away with the subshell and the denial below would report an empty ref
# whatever the actual cause was. It also splits the two failures apart, which
# need different fixes -- nothing configured, versus a configured ref this
# repository does not have.
if ! prism_require_base_branch; then
    printf 'PUSH DENIED — the base branch cannot be read from .prism/prism.yml.\n\n' >&2
    printf 'The reason is above. The gate computes what a push changes against\n' >&2
    printf 'the base branch, and an unreadable configuration is not an answer.\n' >&2
    exit 2
fi

if ! range=$(prism_push_range); then
    printf 'PUSH DENIED — could not resolve the base branch for verification.\n\n' >&2
    printf 'Tried %s and origin/%s (baseBranch in .prism/prism.yml, or PRISM_BASE_BRANCH);\n' \
        "$PRISM_BASE_BRANCH" "$PRISM_BASE_BRANCH" >&2
    printf 'neither ref exists in this repo\n' >&2
    printf '(and the branch has no upstream to fall back to).\n\n' >&2
    printf 'Set baseBranch in .prism/prism.yml to a ref that exists, or fetch it, then push again.\n' >&2
    exit 2
fi

# Test-only override: lets the test suite exercise the prism_changed_files_range
# failure path below deterministically, without needing to construct a real
# stale-ref repo. Read after PRISM_BASE_BRANCH resolution succeeds, exactly
# like PRISM_PUSH_FORCE_MODULES below is read after the range is computed.
if [ -n "${PRISM_PUSH_RANGE_OVERRIDE:-}" ]; then
    range="$PRISM_PUSH_RANGE_OVERRIDE"
fi

if ! changed_files=$(prism_changed_files_range "$range"); then
    printf 'PUSH DENIED — could not compute the changed-file diff for range %s.\n\n' "$range" >&2
    printf 'This usually means the range is no longer valid — a stale @{upstream}\n' >&2
    printf 'pointing at a deleted ref, or a base commit that is gone. Re-fetch, or\n' >&2
    printf 'fix PRISM_BASE_BRANCH / the branch'"'"'s upstream, then push again.\n' >&2
    exit 2
fi
# The override exists for the test suite: it names the modules outright, and
# the push steps then run for exactly those, whatever the range holds.
if [ -n "${PRISM_PUSH_FORCE_MODULES:-}" ]; then
    printf 'prism-verify: module list OVERRIDDEN by PRISM_PUSH_FORCE_MODULES=%s\n' \
        "$PRISM_PUSH_FORCE_MODULES" >&2
    set -- run push --root "$PRISM_ROOT" --force-modules "$PRISM_PUSH_FORCE_MODULES"
else
    set -- run push --root "$PRISM_ROOT" --range "$range"
fi
if [ -n "$deadline" ]; then
    set -- "$@" --deadline "$deadline"
fi

# PRISM_DRY_RUN is the seam that makes range resolution and the plan testable
# without running a build. It stops BEFORE any step runs and says so; it never
# lets a step reach a verdict and then discard it. It DENIES: a hook that exits
# 0 has its stderr routed to a log nobody reads, so a leaked variable must only
# ever over-block.
if [ "${PRISM_DRY_RUN:-}" = "1" ]; then
    printf 'push range: %s\n' "$range" >&2
    printf 'verifying ref: %s\n' "$PRISM_PUSH_HEAD" >&2
    "$PRISM_PY" "$PRISM_LIB_DIR/gate.py" "$@" --dry-run
    printf '\nPUSH DENIED — DRY RUN\n\n' >&2
    printf 'PRISM_DRY_RUN=1 is set, so no step ran: nothing was verified.\n' >&2
    printf 'This is a test-suite seam, not a bypass: unset it to verify.\n' >&2
    exit 2
fi

report=$("$PRISM_PY" "$PRISM_LIB_DIR/gate.py" "$@")
gate_status=$?
case "$gate_status" in
    0|4)
        if [ -n "$report" ]; then
            prism_report "$report"
        fi
        exit 0
        ;;
    2|3)
        # gate.py wrote the reason to stderr: the failing step with its output
        # and re-run command, or why nothing could be verified.
        exit 2
        ;;
    *)
        printf 'PUSH DENIED — lib/gate.py exited %s with %s.\n' "$gate_status" "$PRISM_PY" >&2
        printf 'Nothing was verified. Fix Python or the PRISM engine, then push again.\n' >&2
        exit 2
        ;;
esac
