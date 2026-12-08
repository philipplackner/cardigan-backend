#!/bin/sh
# Shared helpers for the prism-verify hooks.
# Sourced, never executed: defines functions and two variables, runs nothing.

PRISM_ROOT="${PRISM_ROOT:-$(git rev-parse --show-toplevel)}"

# Where lib/*.py live. Every caller defines HOOK_DIR before sourcing this
# file, but the fallback keeps the helpers usable from a bare shell too.
PRISM_LIB_DIR="${PRISM_LIB_DIR:-${HOOK_DIR:+$HOOK_DIR/lib}}"
if [ -z "$PRISM_LIB_DIR" ]; then
    PRISM_LIB_DIR="$PRISM_ROOT/.prism/verify/lib"
fi

# What platform this is: the interpreter's name, the Gradle wrapper's name, a
# hasher that exists, and one spelling for a path.
#
# Sourced here rather than in each gate: there is one place that decides what
# `python3` means on this machine, and it is not each call site's own guess.
. "$PRISM_LIB_DIR/platform.sh"

# One spelling, now that prism_native_path exists. On Windows `git rev-parse
# --show-toplevel` answers `C:/Users/me/repo` while MSYS `pwd` answers
# `/c/Users/me/repo`, and this file strips PRISM_ROOT as a prefix of paths that
# came from the other one -- `${file#"$PRISM_ROOT"/}` below, twice. Two spellings
# of one directory strip nothing, so the "relative" path stayed absolute and
# every path-keyed lookup silently missed.
PRISM_ROOT=$(prism_native_path "$PRISM_ROOT")
PRISM_LIB_DIR=$(prism_native_path "$PRISM_LIB_DIR")

# Print a message where a human will actually see it, then return.
#
# A hook that exits 0 has its stderr routed to the debug log ONLY — never the
# transcript, and Claude never sees it. systemMessage on stdout is the one
# channel an allow path has, so both are emitted: the JSON for the user, the
# stderr copy for the debug log a later investigation reads.
#
# Shared because the Stop gate learned this the hard way. Its "giving up
# after N blocked attempts; NOT verified" notice was printed to stderr on an
# exit-0 path, so the single moment the gate concedes that a turn is ending
# unverified was also the one moment nobody was told about.
prism_report() {
    printf '%s' "$1" >&2
    "$PRISM_PY" -c "$PRISM_PY_LF"'
import json, sys
print(json.dumps({"systemMessage": sys.argv[1]}))
' "$1" 2>/dev/null || true
}

# Both gates MUST call this before deriving anything.
#
#   0 = usable, 1 = no repo root, 2 = the hook and the tree disagree.
#
# PRISM_ROOT is assigned from `git rev-parse`, so a failure leaves it EMPTY
# rather than unset and `set -u` never fires. The module table then grepped
# "/settings.gradle.kts", found nothing, derived no modules, and both gates
# exited 0 having verified nothing — a total silent bypass.
#
# The mismatch that matters is a hook resolving against a DIFFERENT
# repository: it would verify a checkout other than the one being pushed,
# which is worse than not verifying at all because it reports success.
#
# This used to be a string comparison of the two paths, and that is not the
# same question. A git worktree of this repo differs from the main checkout
# on every path while running the same hook code against the same project, so
# the comparison denied it — and because both gates called this before they
# had even read their event, EVERY Bash call from a worktree exited 2,
# `echo hello` included. Agents dispatched into worktrees could not run `pwd`.
#
# So ask the question directly: `--git-common-dir` is the shared .git
# directory, identical for a repo and all of its worktrees and different for
# any unrelated checkout. Verified 2026-08-19 on git 2.44: two worktrees of
# this repo both report /…/the-project/.git while --show-toplevel differs.
#
# Fail closed: if git cannot answer for either side, the answer is "cannot
# prove they are the same repository", which denies.
prism_require_root() {
    # Any git work tree is a usable root since 1.0: what the repository is made
    # of is prism.yml's to say, read by lib/config.py with its own refusals.
    # 0.8.1 required settings.gradle.kts here, which made PRISM Gradle-only.
    if [ -z "$PRISM_ROOT" ] || [ ! -d "$PRISM_ROOT" ] || \
            ! git -C "$PRISM_ROOT" rev-parse --is-inside-work-tree >/dev/null 2>&1; then
        return 1
    fi
    if [ -n "${HOOK_DIR:-}" ]; then
    # TWO dirnames, not three. The engine installs to <root>/.prism/verify and
    # lives at <root>/core/verify in the product repo: both are two levels
    # below the repository root. It was three when the engine sat at
    # <root>/.claude/hooks/<the old engine directory>, and this line carried no
    # string, so the rename pass walked straight past it -- the relocation
    # surfaced it only because the fixtures moved in the same commit and the
    # whole suite went red. Anchor any future move here.
        prism_implied_root=$(dirname "$(dirname "$HOOK_DIR")")
        if [ "$prism_implied_root" = "$PRISM_ROOT" ]; then
            return 0
        fi
        prism_tree_repo=$(git -C "$PRISM_ROOT" rev-parse \
            --path-format=absolute --git-common-dir 2>/dev/null)
        prism_hook_repo=$(git -C "$prism_implied_root" rev-parse \
            --path-format=absolute --git-common-dir 2>/dev/null)
        if [ -z "$prism_tree_repo" ] || [ -z "$prism_hook_repo" ] || \
                [ "$prism_tree_repo" != "$prism_hook_repo" ]; then
            return 2
        fi
    fi
    return 0
}

# Resolves the base branch every gate computes its change scope against, into
# PRISM_BASE_BRANCH. Returns 1, having said why on stderr, when it cannot.
#
# Since 1.0 it is `baseBranch` in .prism/prism.yml, which defaults to `main`
# (docs/handoff/CONFIG.md). 0.8.1 refused a missing value because its default
# was a guess baked into the gate; 1.0's default is stated in the reference and
# written by the installer, and the push and turn gates still refuse a branch
# that does not resolve. An unreadable or invalid prism.yml still denies here,
# rather than substituting anything.
#
# The environment still wins, and only as an override: scope.sh's `--base=` and
# the test suite both set PRISM_BASE_BRANCH directly. It can redirect the value,
# never disable the requirement for one.
prism_require_base_branch() {
    if [ -n "${PRISM_BASE_BRANCH:-}" ]; then
        return 0
    fi
    # From .prism/prism.yml, through the validator: an invalid file is refused
    # with its own sentences rather than half-read. `main` when unset.
    if ! PRISM_BASE_BRANCH=$("$PRISM_PY" "$PRISM_LIB_DIR/config.py" get baseBranch \
            --root "$PRISM_ROOT"); then
        printf 'The gate cannot compute a change scope without a valid .prism/prism.yml.\n' >&2
        PRISM_BASE_BRANCH=""
        return 1
    fi
    return 0
}

# Resolves the merge base, trying the local ref then the remote-tracking one.
# Prints nothing and returns 1 when the base cannot be determined — callers
# MUST treat that as a hard error, never as "nothing changed".
prism_merge_base() {
    prism_require_base_branch || return 1
    for ref in "$PRISM_BASE_BRANCH" "origin/$PRISM_BASE_BRANCH"; do
        base=$(git -C "$PRISM_ROOT" merge-base "$ref" HEAD 2>/dev/null)
        if [ -n "$base" ]; then
            printf '%s\n' "$base"
            return 0
        fi
    done
    return 1
}

# The range a push would send. Falls back to the base-branch merge-base
# when the branch has no upstream, which is the case for a first push.
# Returns 1 and prints nothing when neither an upstream nor the base can
# be resolved — the caller MUST treat that as a hard error.
prism_push_range() {
    head="${PRISM_PUSH_HEAD:-HEAD}"
    upstream=$(git -C "$PRISM_ROOT" rev-parse --abbrev-ref \
        --symbolic-full-name "$head@{upstream}" 2>/dev/null)
    if [ -n "$upstream" ]; then
        printf '%s..%s\n' "$upstream" "$head"
        return 0
    fi
    base=$(prism_merge_base) || return 1
    printf '%s..%s\n' "$base" "$head"
}

# Returns 1 and prints nothing when `git diff` itself fails on the given
# range (a stale @{upstream} pointing at a deleted ref, a range whose base
# commit is gone, ...) — the caller MUST treat that as a hard error, not as
# an empty diff. Piping straight into `sort -u` the way this used to work
# hid a `git diff` failure completely: `sort` on empty stdin still exits 0.
prism_changed_files_range() {
    output=$(git -C "$PRISM_ROOT" diff --name-only "$1" 2>/dev/null) || return 1
    printf '%s\n' "$output" | sort -u
}
