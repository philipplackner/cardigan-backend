#!/bin/sh
# Stop hook — the `turn` gate: before the agent ends its turn, the `gates.turn`
# steps of .prism/prism.yml pass for everything the change reaches.
#
# This file is the HARNESS half: the event, the loop guard, the block budget,
# the sign-off and the pass cache. What runs -- which modules, which commands,
# what blocks -- is lib/gate.py's, read from prism.yml, and shared with the
# subagent and push gates.
#
# Exit 0 = let the agent stop. Exit 2 = block, reason on stderr.
set -u

HOOK_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
# shellcheck disable=SC1091
. "$HOOK_DIR/lib/affected.sh"

# Overridable so the test suite never collides with real developer state
# (the pass-cache is a real artifact of real verified runs).
STATE_DIR="${PRISM_STATE_DIR:-$HOOK_DIR/state}"
# The subagent gate runs this gate over a worktree of its own, with that
# worktree's own budget, sign-off and pass cache (ADR 0040).
if [ "${1:-}" = "--state-dir" ]; then
    if [ -z "${2:-}" ]; then
        printf 'VERIFICATION BLOCKED — stop-gate.sh: --state-dir needs a directory.
' >&2
        exit 2
    fi
    STATE_DIR=$2
    shift 2
fi
PASS_FILE="$STATE_DIR/stop-last-pass"

# The fingerprint of the tree as it stood the last time this gate exited 0 —
# a verified pass, a legitimate short-circuit, or the loud give-up. Written
# ONLY by this gate, at the moment it renders that verdict.
#
# It was once written by a UserPromptSubmit hook instead ("what did the tree
# look like when this turn started"), and that was the hole: the baseline was
# rewritten on EVERY prompt, including the prompt after an Esc-interrupt, so
# code a turn had half-written when it was interrupted — code no gate had ever
# seen — was absorbed into the baseline and the next stop skipped it silently.
# A baseline only this gate writes cannot absorb anything this gate has not at
# least reported on.
SIGNOFF_FILE="$STATE_DIR/stop-signoff"

BLOCK_COUNT_FILE="$STATE_DIR/stop-block-count"
PRISM_MAX_BLOCKS="${PRISM_MAX_BLOCKS:-3}"

prism_block_count() {
    count=0
    if [ -f "$BLOCK_COUNT_FILE" ]; then
        count=$(cat "$BLOCK_COUNT_FILE" 2>/dev/null || printf '0')
        case "$count" in ''|*[!0-9]*) count=0 ;; esac
    fi
    printf '%s' "$count"
}

# Every deny goes through here so the budget is always accounted for.
stop_block() {
    mkdir -p "$STATE_DIR"
    printf '%s' "$(( $(prism_block_count) + 1 ))" > "$BLOCK_COUNT_FILE"
    exit 2
}

# The whole working tree's content, plus prism.yml (lib/gate.py fingerprint).
# Empty when git cannot answer, which callers treat as "cannot tell".
stop_fingerprint() {
    "$PRISM_PY" "$PRISM_LIB_DIR/gate.py" fingerprint --root "$PRISM_ROOT" 2>/dev/null
}

# Record the tree as signed off. The verified-pass path passes the
# fingerprint it captured BEFORE the steps ran: they take minutes, and work
# written into the tree during that window (a parallel session, the user in an
# editor) was otherwise absorbed into a fingerprint computed at the end —
# signed off without any step having seen it. The short-circuit paths call
# this with no argument and fingerprint now, because they run no steps and
# leave no such window.
#
# Best-effort by design: a fingerprint that cannot be computed just means the
# next stop verifies instead of skipping, and this only ever runs on a path
# that is already exiting 0.
stop_signoff() {
    signoff_now="${1:-}"
    if [ -z "$signoff_now" ]; then
        prism_require_root || return 0
        signoff_now=$(stop_fingerprint)
        [ -n "$signoff_now" ] || return 0
    fi
    mkdir -p "$STATE_DIR"
    printf '%s' "$signoff_now" > "$SIGNOFF_FILE"
}

input=$(cat)

# --- short-circuit 1: the loop guard --------------------------------------
# Set once the agent is already continuing because this hook blocked. Without
# it, a failure the agent cannot fix becomes an infinite block cycle.
active=$(printf '%s' "$input" | "$PRISM_PY" -c "$PRISM_PY_LF"'
import sys, json
try:
    event = json.load(sys.stdin)
except Exception:
    print("unparseable")
else:
    print("yes" if event.get("stop_hook_active") else "no")
' 2>/dev/null)

if [ "$active" != "yes" ] && [ "$active" != "no" ]; then
    prism_report 'prism-verify: could not read the Stop event (unparseable JSON, or no Python interpreter); verifying anyway.
prism-verify: the stop_hook_active loop guard is unavailable this run.
'
fi
# stop_hook_active is a BOOLEAN — it says a block happened, not how many.
# Treating it as "give up immediately" meant the gate blocked once, the agent
# claimed a fix, and the very next Stop was allowed unconditionally: the turn
# that mattered most was the one turn never verified. A bounded counter keeps
# the anti-infinite-loop property while still checking the fix.
# A stop that is NOT a continuation is a fresh user turn, and the budget is
# per turn-chain.
if [ "$active" = "no" ]; then
    mkdir -p "$STATE_DIR"
    printf '0' > "$BLOCK_COUNT_FILE"
fi

# The budget check runs BEFORE any deny path — the root check included. A
# deny that fires ahead of it is a deny outside the budget.
# An UNREADABLE event (no Python, malformed JSON) loses the loop guard, so the
# count alone decides: without this, a machine whose Python broke blocked
# every stop forever, because the give-up below only fired on `yes`.
if [ "$active" != "no" ] && [ "$(prism_block_count)" -ge "$PRISM_MAX_BLOCKS" ]; then
    # ONE MORE RUN BEFORE SAYING "BROKEN". The budget was spent on earlier
    # attempts, and the tree may have moved since: measured in the M3 matrix,
    # where the install's own on-ramp turned the failing step to observe after
    # three blocks, and the fourth stop still announced the work as broken.
    # A pass here is an ordinary pass; only a failure gives up.
    giveup_failure=""
    if [ -z "${PRISM_STOP_FORCE_MODULES:-}" ] && prism_require_root; then
        giveup_failure=$("$PRISM_PY" "$PRISM_LIB_DIR/gate.py" run turn --root "$PRISM_ROOT" 2>&1 >/dev/null)
        case $? in
            0|4)
                mkdir -p "$STATE_DIR"
                printf '0' > "$BLOCK_COUNT_FILE"
                stop_signoff
                exit 0
                ;;
        esac
    fi
    if [ "$active" != "yes" ]; then
        # Nothing tells a fresh turn from a continuation here, so the count is
        # reset after the give-up: the next turn gets its own budget.
        printf '0' > "$BLOCK_COUNT_FILE"
    fi
    giveup_message=$(printf 'prism-verify: giving up after %s blocked attempts. The turn steps never
passed, so this turn is ending UNVERIFIED and the work is still broken.
Run the failing command yourself to see what it says.' "$PRISM_MAX_BLOCKS")
    if [ -n "$giveup_failure" ]; then
        giveup_message="$giveup_message

$giveup_failure"
    fi
    prism_report "$giveup_message
"
    # The give-up is a verdict too: the state was REPORTED, so later turns
    # that leave the tree exactly here are not re-gated. The push gate is the
    # backstop that keeps it off the remote. Never under a forced scope: the
    # report covered the named modules, and a repo-wide sign-off would launder
    # everything else.
    if [ -z "${PRISM_STOP_FORCE_MODULES:-}" ]; then
        stop_signoff
    fi
    exit 0
fi

prism_require_root
root_status=$?
if [ "$root_status" -ne 0 ]; then
    printf 'VERIFICATION BLOCKED — no usable repository root.\n\n' >&2
    printf 'PRISM_ROOT resolved to [%s]. Either it is not a git work tree, or\n' \
        "$PRISM_ROOT" >&2
    printf 'the hook lives under a different checkout than the working tree.\n' >&2
    printf 'Either way nothing would be verified — and verifying the wrong tree\n' >&2
    printf 'is worse than not verifying.\n' >&2
    stop_block
fi

# The tree's fingerprint, taken once and BEFORE any step runs, so every
# verdict below describes the tree the steps actually saw. Empty means git
# could not answer: then nothing short-circuits and no sign-off is written.
pre_gate_fingerprint=$(stop_fingerprint) || pre_gate_fingerprint=""

# --- short-circuit 2: nothing moved since the last sign-off ----------------
# "Did anything change since this gate last rendered a verdict." A missing or
# unreadable sign-off means "cannot tell", and cannot-tell verifies. That is
# also why an interrupted turn's work cannot slip through here: nothing signed
# it off, so the fingerprints differ and the steps run.
#
# Skipped under PRISM_STOP_FORCE_MODULES: that seam names the scope outright.
if [ -z "${PRISM_STOP_FORCE_MODULES:-}" ] && [ -n "$pre_gate_fingerprint" ] &&
        [ "$pre_gate_fingerprint" = "$(cat "$SIGNOFF_FILE" 2>/dev/null)" ]; then
    exit 0
fi

# --- short-circuit 3: this exact tree already passed -----------------------
# Separate from the sign-off: a give-up signs off without passing, and a tree
# that passed, changed and changed back matches here but not the sign-off.
if [ -z "${PRISM_STOP_FORCE_MODULES:-}" ] && [ "${PRISM_DRY_RUN:-}" != "1" ] &&
        [ -n "$pre_gate_fingerprint" ] &&
        [ "$pre_gate_fingerprint" = "$(cat "$PASS_FILE" 2>/dev/null)" ]; then
    stop_signoff "$pre_gate_fingerprint"
    exit 0
fi

# --- the steps --------------------------------------------------------------
set -- run turn --root "$PRISM_ROOT"
if [ -n "${PRISM_STOP_FORCE_MODULES:-}" ]; then
    set -- "$@" --force-modules "$PRISM_STOP_FORCE_MODULES"
elif [ -f "$SIGNOFF_FILE" ]; then
    # What moved since the last verdict. If none of it is anything a step
    # looks at -- Markdown while drafting, say -- the gate signs off without
    # re-running every step over the whole branch (gate.py exit 4).
    set -- "$@" --since "$(cat "$SIGNOFF_FILE" 2>/dev/null)"
fi
# The dry run DENIES rather than allowing. It runs no step, so it has no
# verdict — and a hook that exits 0 has its stderr routed to the debug log
# only. Exiting 0 would make PRISM_DRY_RUN=1 in the environment a silent
# bypass. Denying means a leaked variable can only ever over-block, loudly.
if [ "${PRISM_DRY_RUN:-}" = "1" ]; then
    "$PRISM_PY" "$PRISM_LIB_DIR/gate.py" "$@" --dry-run
    printf '\nVERIFICATION BLOCKED — DRY RUN\n\n' >&2
    printf 'PRISM_DRY_RUN=1 is set, so no step ran: nothing was verified.\n' >&2
    printf 'This is a test-suite seam, not a bypass: unset it to verify.\n' >&2
    stop_block
fi

report=$("$PRISM_PY" "$PRISM_LIB_DIR/gate.py" "$@")
gate_status=$?
case "$gate_status" in
    0)
        mkdir -p "$STATE_DIR"
        printf '0' > "$BLOCK_COUNT_FILE"
        # A forced-scope pass verified only what the seam named; a repo-wide
        # sign-off from it would launder every OTHER module's unverified work.
        if [ -z "${PRISM_STOP_FORCE_MODULES:-}" ] && [ -n "$pre_gate_fingerprint" ]; then
            printf '%s' "$pre_gate_fingerprint" > "$PASS_FILE"
            stop_signoff "$pre_gate_fingerprint"
        fi
        if [ -n "$report" ]; then
            prism_report "$report"
        fi
        exit 0
        ;;
    4)
        # Nothing in this change is anything a turn step checks.
        if [ -z "${PRISM_STOP_FORCE_MODULES:-}" ]; then
            stop_signoff "$pre_gate_fingerprint"
        fi
        exit 0
        ;;
    2)
        # gate.py has written the failing step, its output and the re-run
        # command to stderr, which the harness shows the agent.
        stop_block
        ;;
    *)
        # 3, or anything unexpected (Python missing, a crash): cannot tell is
        # not passed. gate.py said why on stderr when it could.
        if [ "$gate_status" -ne 3 ]; then
            printf 'VERIFICATION BLOCKED — lib/gate.py exited %s with %s.\n' \
                "$gate_status" "$PRISM_PY" >&2
            printf 'Nothing was verified. Fix Python or the PRISM engine, then retry.\n' >&2
        fi
        stop_block
        ;;
esac
