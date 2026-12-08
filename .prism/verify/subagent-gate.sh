#!/bin/sh
# SubagentStop hook — the `turn` steps at the SUBAGENT boundary.
#
# Why this exists: a harness that gates only Stop and the push leaves subagents
# gated by nothing at all. Ten of them once wrote several thousand lines with
# zero gate coverage, and a module that did not compile sat in the tree until
# the MAIN agent's Stop hook caught it — one whole turn later, after nine other
# subagents had built on top of it.
#
# A subagent in a worktree of its own gets the turn gate itself, over that
# worktree (ADR 0040): nothing else re-checks a tree the main agent's Stop gate
# never looks at. See "a subagent in its own worktree" below.
#
# For a subagent in the shared checkout this gate is deliberately NARROWER
# than stop-gate.sh, and the differences are the point (lib/gate.py
# `run subagent`):
#
#   * scope is the modules with uncommitted work in the subagent's own tree,
#     never the whole branch;
#   * only the per-module turn steps run ({module}, {modules}, {path}). A
#     repository-wide step would block this subagent over another one's work;
#   * it does NOT widen to dependents, and a file outside every module is
#     passed over rather than re-checking everything. Both are the Stop gate's
#     job, which still runs afterwards over the whole turn's work. This gate is
#     a fast fail at the boundary, not a second full verification;
#   * it skips subagents that cannot edit files at all. See
#     prism_agent_is_read_only below.
#
# Exit 0 = let the subagent stop. Exit 2 = block, reason on stderr.
set -u

HOOK_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)

# The event is read below BEFORE lib/affected.sh is sourced, so the
# interpreter must be resolved first. The harness dispatcher (prism-hook)
# exports PRISM_PY, which hid this; a direct call had none, the event read
# failed under `set -u`, and the gate verified the wrong tree.
if [ -z "${PRISM_PY:-}" ] || [ -z "${PRISM_PY_LF:-}" ]; then
    # shellcheck disable=SC1091
    . "$HOOK_DIR/lib/platform.sh"
fi

input=$(cat)

# The subagent may be working in a git worktree of its own, so the tree to
# verify is the one the EVENT names, not whatever directory this hook was
# spawned in. Read before sourcing affected.sh, which resolves PRISM_ROOT.
#
# Tab-separated so an empty field stays a field. A failure here leaves the
# defaults in place rather than denying: unlike the push gate, this hook is
# not the last line of defence — stop-gate.sh re-verifies the same work with
# a wider scope — so an unreadable event is reported and verified anyway.
event=$(printf '%s' "$input" | "$PRISM_PY" -c "$PRISM_PY_LF"'
import sys, json
try:
    data = json.load(sys.stdin)
except Exception:
    print("\t\t")
else:
    print("\t".join([
        str(data.get("cwd") or ""),
        str(data.get("agent_id") or ""),
        str(data.get("agent_type") or ""),
    ]))
' 2>/dev/null) || event=""

if [ -z "$event" ]; then
    printf 'prism-verify: could not read the SubagentStop event; verifying the default tree.\n' >&2
    event="$(printf '\t\t')"
fi

event_cwd=$(printf '%s' "$event" | cut -f1)
agent_id=$(printf '%s' "$event" | cut -f2)
agent_type=$(printf '%s' "$event" | cut -f3)
[ -n "$agent_id" ] || agent_id="unknown"
[ -n "$agent_type" ] || agent_type="subagent"

# --- can this subagent fix a build failure at all? ------------------------
# Blocking a READ-ONLY subagent is nonsense. It has no Edit or Write tool, so
# the failing module is not something it can act on — and the tree it would
# be denied over is not one it wrote. Subagents share the main checkout
# unless they were dispatched into a worktree, so what this gate sees when a
# search or review agent stops is the MAIN agent's uncommitted work. Every
# such agent was paying for a Gradle build and then being refused its own
# stop over code it could not open a file in.
#
# The answer is read from the agent's OWN definition rather than from a list
# that goes stale: .claude/agents/<type>.md declares its tools, and an agent
# whose tools include neither Edit nor Write cannot change the tree. An agent
# with no definition file is VERIFIED — unknown means gate, not skip. The
# only names hardcoded are Claude Code's built-in read-only agents, which
# ship no definition file here to read.
#
# This narrows the gate, so it is worth being exact about what still covers
# the skipped case: everything. The Stop gate rebuilds the same modules, with
# dependents included, before the turn can end. Nothing reaches a commit or a
# push on the strength of this skip.
prism_agent_is_read_only() {
    # The type comes off an event, so it never becomes a path segment
    # unchecked.
    case "$1" in
        ''|*[!A-Za-z0-9._:-]*) return 1 ;;
    esac
    # Two dirnames to the repository root, then an EXPLICIT .claude/agents.
    # It used to be two dirnames and a bare `agents`, which worked only because
    # the engine itself lived at <root>/.claude/hooks/prism-verify, so `..`/`..`
    # landed inside the harness directory. The engine is harness-neutral now:
    # the same arithmetic pointed at <root>/agents, every definition silently
    # stopped being found, and every read-only subagent went back to paying for
    # a Gradle build — fail-closed, so nothing unsafe, but the exact regression
    # this function's comment above records as fixed.
    #
    # Resolved from HOOK_DIR rather than PRISM_ROOT deliberately: this runs
    # BEFORE PRISM_ROOT is derived from the event's cwd below, and it must keep
    # working for a subagent that stopped in a worktree of the same repository.
    #
    # The PATH is corrected here. The Claude Code SPECIFICITY is not, and is
    # not a path problem: the location and the `tools:` frontmatter format are
    # both this harness's. Antigravity has no subagent boundary at all, and
    # Cursor and Codex describe agents differently. Translating that is the
    # shim's job in Phase 4; this line only stops the gate being wrong for the
    # harness it does support.
    prism_agent_definition="$(dirname "$(dirname "$HOOK_DIR")")/.claude/agents/$1.md"
    if [ -f "$prism_agent_definition" ]; then
        prism_agent_tools=$(sed -n '1,20s/^tools:[[:space:]]*//p' \
            "$prism_agent_definition")
        # No `tools:` line means the agent inherits every tool, Edit included.
        [ -n "$prism_agent_tools" ] || return 1
        case "$prism_agent_tools" in
            *Edit*|*Write*|\*) return 1 ;;
        esac
        return 0
    fi
    case "$1" in
        Explore|Plan) return 0 ;;
    esac
    return 1
}

if prism_agent_is_read_only "$agent_type"; then
    exit 0
fi

if [ -z "${PRISM_ROOT:-}" ] && [ -n "$event_cwd" ] && [ -d "$event_cwd" ]; then
    PRISM_ROOT=$(git -C "$event_cwd" rev-parse --show-toplevel 2>/dev/null)
    export PRISM_ROOT
fi

# shellcheck disable=SC1091
. "$HOOK_DIR/lib/affected.sh"

STATE_DIR="${PRISM_STATE_DIR:-$HOOK_DIR/state}"
PASS_DIR="$STATE_DIR/subagent-pass"
BLOCK_COUNT_FILE="$STATE_DIR/subagent-block-$agent_id"

# One block, then a report. A subagent frequently CANNOT fix what it broke —
# the fix may be outside its brief, or in another subagent's module — and a
# gate that blocks it forever turns a compile error into a hung wave. So the
# budget is deliberately smaller than the Stop gate's three: block once with
# the failing output, and if it comes back still broken, let it stop and say
# so loudly instead.
#
# Letting it stop is NOT letting it through. The main agent's Stop gate
# rebuilds the same modules with dependents included before the turn can end,
# so broken work still cannot survive the turn — it just stops costing the
# wave its remaining subagents. The report exists so nobody has to wait for
# that to find out.
PRISM_MAX_SUBAGENT_BLOCKS="${PRISM_MAX_SUBAGENT_BLOCKS:-1}"

prism_subagent_block_count() {
    count=0
    if [ -f "$BLOCK_COUNT_FILE" ]; then
        count=$(cat "$BLOCK_COUNT_FILE" 2>/dev/null || printf '0')
        case "$count" in ''|*[!0-9]*) count=0 ;; esac
    fi
    printf '%s' "$count"
}

# Exit 0 routes stderr to the debug log only, so a report printed there would
# reach nobody. lib/affected.sh's prism_report puts the same text on
# systemMessage, which is the one channel that surfaces from an allow path.
prism_subagent_report() {
    prism_report "$1"
    exit 0
}

prism_require_root
root_status=$?
if [ "$root_status" -ne 0 ]; then
    message="prism-verify: the subagent [$agent_type] stopped in a tree this gate cannot verify
(PRISM_ROOT=[$PRISM_ROOT], event cwd=[$event_cwd]). Its work was NOT checked
at the subagent boundary. The Stop gate still covers it before the turn ends."
    prism_subagent_report "$message"
fi

# --- a subagent in its own worktree: the turn gate, over that worktree -----
# The narrowing below rests on the Stop gate re-checking the same work, and it
# does not when the subagent worked in another worktree of this repository:
# the main agent's Stop gate checks the checkout PRISM is installed in. So
# that worktree gets the turn gate itself (ADR 0040), from stop-gate.sh, with
# a budget, sign-off and pass cache of its own.
#
# The reference is the checkout this script is installed in, never this
# process's working directory: Claude Code runs the SubagentStop hook INSIDE
# the subagent's worktree (measured 2026-12-07, harness-capability-matrix.md).
# The subagent's own event goes through unchanged, so its stop_hook_active
# gives each new subagent a fresh budget, as a new turn gets one at Stop.
installed_root=$(git -C "$HOOK_DIR" rev-parse --show-toplevel 2>/dev/null) || installed_root=""
if [ -n "$installed_root" ] &&
        [ "$PRISM_ROOT" != "$(prism_native_path "$installed_root")" ]; then
    worktree_key=$(printf '%s' "$PRISM_ROOT" | prism_sha256)
    worktree_state="$STATE_DIR/worktree/$worktree_key"
    find "$STATE_DIR/worktree" -mindepth 1 -maxdepth 1 -type d -mtime +7 \
        -exec rm -rf {} + 2>/dev/null
    mkdir -p "$worktree_state"
    touch "$worktree_state"
    printf '%s' "$input" | PRISM_ROOT="$PRISM_ROOT" \
        sh "$HOOK_DIR/stop-gate.sh" --state-dir "$worktree_state"
    exit $?
fi

# --- the per-module turn steps, for what this subagent left ---------------
# From the working tree, never from the subagent's own account of its scope.
# A subagent that edited outside its brief is precisely the case worth
# catching. There is deliberately no force-modules seam here: this gate's
# tests drive it through a fixture repository's real working tree, so the
# shipped code has no such variable to leak.
#
# The pass marker is keyed by the tree's fingerprint rather than one "last
# pass" slot: the situation this gate exists for is SEVERAL subagents stopping
# at once, and one shared slot would thrash between their trees.
current_hash=$("$PRISM_PY" "$PRISM_LIB_DIR/gate.py" fingerprint --root "$PRISM_ROOT" 2>/dev/null) \
    || current_hash=""
if [ "${PRISM_DRY_RUN:-}" != "1" ] && [ -n "$current_hash" ] && [ -f "$PASS_DIR/$current_hash" ]; then
    exit 0
fi

# --- dry run: report the plan, then DENY ----------------------------------
# Same rule as the other two gates. It runs no step, so it has no verdict,
# and exiting 0 would make a leaked PRISM_DRY_RUN=1 a silent bypass.
if [ "${PRISM_DRY_RUN:-}" = "1" ]; then
    "$PRISM_PY" "$PRISM_LIB_DIR/gate.py" run subagent --root "$PRISM_ROOT" --dry-run
    printf '\nSUBAGENT BLOCKED — DRY RUN\n\n' >&2
    printf 'PRISM_DRY_RUN=1 is set, so no step ran: nothing was verified.\n' >&2
    printf 'This is a test-suite seam, not a bypass: unset it to verify.\n' >&2
    exit 2
fi

failure_file=$(mktemp "${TMPDIR:-/tmp}/prism-subagent.XXXXXX")
report=$("$PRISM_PY" "$PRISM_LIB_DIR/gate.py" run subagent --root "$PRISM_ROOT" 2>"$failure_file")
gate_status=$?
failure=$(cat "$failure_file" 2>/dev/null)
rm -f "$failure_file"

case "$gate_status" in
    0|4)
        if [ -n "$current_hash" ]; then
            mkdir -p "$PASS_DIR"
            : > "$PASS_DIR/$current_hash"
        fi
        rm -f "$BLOCK_COUNT_FILE"
        # The markers are tiny and content-keyed, so they accumulate one per
        # distinct tree state — and the block counters one per agent id. Age
        # both out rather than letting the directory grow forever.
        find "$PASS_DIR" -type f -mtime +7 -delete 2>/dev/null
        find "$STATE_DIR" -maxdepth 1 -name 'subagent-block-*' -mtime +7 -delete \
            2>/dev/null
        if [ -n "$report" ]; then
            prism_report "$report"
        fi
        exit 0
        ;;
    2)
        if [ "$(prism_subagent_block_count)" -ge "$PRISM_MAX_SUBAGENT_BLOCKS" ]; then
            message="prism-verify: the subagent [$agent_type] left work that fails a turn step and
did not fix it when blocked. Letting it stop so the wave is not held up — the
work is STILL BROKEN:

$failure

The Stop gate will refuse to end the turn until it passes."
            prism_subagent_report "$message"
        fi
        mkdir -p "$STATE_DIR"
        printf '%s' "$(( $(prism_subagent_block_count) + 1 ))" > "$BLOCK_COUNT_FILE"
        printf '%s\n' "$failure" >&2
        exit 2
        ;;
    *)
        # Cannot verify. Unlike the push gate, this hook is not the last line
        # of defence — stop-gate.sh re-verifies the same work with a wider
        # scope — so it reports instead of blocking.
        message="prism-verify: the subagent [$agent_type]'s work was NOT checked at the subagent
boundary (lib/gate.py exited $gate_status):

$failure

The Stop gate still covers it before the turn ends."
        prism_subagent_report "$message"
        ;;
esac
