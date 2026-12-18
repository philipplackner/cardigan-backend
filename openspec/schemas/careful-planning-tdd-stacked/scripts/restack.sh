#!/usr/bin/env bash
# Keeps the slice branches of a change stacked: each branch starts at the tip
# of the one below it, the lowest open one on the base. The slices and their
# branches come from openspec/changes/<change>/slices.md: a "## S<n>" heading
# per slice, with a line "- **Branch**: `<change>/<topic>`" below it.
#
# A run does three things:
#   1. Moves fixes down. A commit that carries the trailer "Slice: S<n>" of a
#      lower slice is copied to that slice's branch (to the lowest open slice if
#      S<n> is merged). A fix that doesn't apply there stays where it is.
#   2. Rebases every open slice branch onto the one below it, and the lowest
#      open one onto --base if given. Branches that are already in place keep
#      their commits.
#   3. Runs the check on every open slice branch.
#
# Never amend or rebase a slice branch by hand: the script finds a slice's own
# commits by where its branch leaves the one below.
#
# Exit codes: 0 done, 1 error, 3 stopped at a conflict, 4 a check failed.
# Works with the bash 3.2 that ships with macOS. Needs git 2.26 or later.

set -euo pipefail

usage() {
  cat <<'EOF'
Usage: restack.sh --change <id> [options]
       restack.sh --change <id> --continue [--check "<cmd>"]
       restack.sh --change <id> --abort

  --change <id>     Change id; slices.md of the change names each slice's branch
  --base <ref>      Put the lowest open slice on this ref. Without it, that
                    slice stays where it is.
  --merged S1[,S2]  Slices already merged into the base. Needs --base.
  --keep <sha>      Don't move this commit down. Can be given several times.
  --check "<cmd>"   Command run on every open slice branch
  --continue        Go on after the conflicted files are resolved and staged
  --abort           Put every slice branch back to where it was
  -h, --help        Show this help
EOF
}

die() { echo "error: $*" >&2; exit 1; }

change=""; base=""; merged=""; check=""; keep=""; mode="start"
while [ $# -gt 0 ]; do
  case "$1" in
    --change|--base|--merged|--check|--keep)
      [ $# -ge 2 ] || die "$1 needs a value"
      case "$1" in
        --change) change="$2" ;;
        --base) base="$2" ;;
        --merged) merged="$2" ;;
        --check) check="$2" ;;
        --keep) keep="$keep $(git rev-parse --verify --quiet "$2^{commit}")" || die "commit $2 not found" ;;
      esac
      shift 2 ;;
    --continue) mode="continue"; shift ;;
    --abort) mode="abort"; shift ;;
    -h|--help) usage; exit 0 ;;
    *) usage >&2; die "unknown argument: $1" ;;
  esac
done
[ -n "$change" ] || { usage >&2; exit 1; }

cd "$(git rev-parse --show-toplevel)"
run_dir="$(cd "$(git rev-parse --git-common-dir)" && pwd)/tdd-state/$change/restack"

g() { git -c core.editor=true -c rebase.updateRefs=false -c rebase.autoSquash=false -c rebase.autoStash=false "$@"; }
tip() { git rev-parse --verify --quiet "refs/heads/$1^{commit}"; }
rebasing() { [ -d "$(git rev-parse --git-path rebase-merge)" ] || [ -d "$(git rev-parse --git-path rebase-apply)" ]; }
clean() { git diff --quiet && git diff --cached --quiet; }
is_merged() { case ",$merged," in *",S$1,"*) return 0 ;; *) return 1 ;; esac; }

original=""
at_conflict=0
switch_back() {
  [ "$at_conflict" -eq 0 ] && [ -n "$original" ] || return 0
  rebasing && return 0
  case "$original" in
    branch:*) [ "$(git branch --show-current)" = "${original#branch:}" ] \
      || git switch --quiet "${original#branch:}" || echo "warning: could not switch back to ${original#branch:}" >&2 ;;
    commit:*) git switch --quiet --detach "${original#commit:}" || true ;;
  esac
}
trap switch_back EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

# "<n> <branch>" per slice, from slices.md, lowest first. Filled before a new run.
slice_map=""
number() { printf '%s' "$slice_map" | awk -v b="$1" '$2 == b { print $1 }'; }
branch_of() { printf '%s' "$slice_map" | awk -v n="$1" '$1 == n { print $2 }'; }
# The slice branches that exist, lowest slice first.
all_branches() {
  local n b
  printf '%s\n' "$slice_map" | while read -r n b; do
    [ -z "$(tip "$b")" ] || echo "$b"
  done
}

read_slices() {
  local file="openspec/changes/$change/slices.md" n b topic seen=""
  [ -f "$file" ] || die "$file not found; check out a branch of the change"
  slice_map="$(awk '
    /^## S[0-9]+([^0-9]|$)/ {
      if (n != "") print n, "-"
      n = $2; sub(/^S/, "", n); sub(/[^0-9].*$/, "", n); next
    }
    /^## / { if (n != "") print n, "-"; n = ""; next }
    n != "" && /^- \*\*Branch\*\*:/ {
      v = $0; sub(/^- \*\*Branch\*\*:[[:space:]]*/, "", v); gsub(/`/, "", v); sub(/[[:space:]]+$/, "", v)
      print n, (v == "" ? "-" : v); n = ""
    }
    END { if (n != "") print n, "-" }
  ' "$file" | sort -n)"
  [ -n "$slice_map" ] || die "$file defines no slices (## S<n> headings)"
  while read -r n b; do
    [ "$b" != "-" ] || die "S$n in $file has no '- **Branch**: \`$change/<topic>\`' line"
    topic="${b#"$change"/}"
    [ "$topic" != "$b" ] && [[ "$topic" =~ ^[a-z0-9]+(-[a-z0-9]+)*$ ]] \
      || die "branch '$b' of S$n in $file is not $change/<topic> (lowercase words joined by hyphens)"
    case " $seen " in *" $n "*) die "S$n appears twice in $file" ;; *" $b "*) die "two slices use the branch $b in $file" ;; esac
    seen="$seen $n $b"
  done <<EOF2
$slice_map
EOF2
  [ -z "$(tip "$change")" ] \
    || die "a branch named '$change' exists; git can't keep it next to $change/<topic>. Rename it first: git branch -m $change <other name>"
}

stop_at_conflict() {
  at_conflict=1
  rm -f "$run_dir/expected-tree"
  {
    echo "CONFLICT: rebasing $1 stopped. Conflicted files:"
    git diff --name-only --diff-filter=U | sed 's/^/  /'
    echo "Resolve and 'git add' them, then run: restack.sh --change $change --continue"
    echo "To undo everything: restack.sh --change $change --abort"
  } >&2
  exit 3
}

# Works through the plan: one "<branch> <onto> <fork>" line per open branch.
rebase_all() {
  local branch onto fork
  while [ -s "$run_dir/plan" ]; do
    read -r branch onto fork < "$run_dir/plan"
    if [ "$(cat "$run_dir/current" 2>/dev/null)" != "$branch" ]; then
      echo "$branch" > "$run_dir/current"
      echo "Restacking $branch on $onto"
      if ! g rebase --quiet --onto "$onto" "$fork" "$branch" >"$run_dir/log" 2>&1; then
        rebasing && stop_at_conflict "$branch"
        cat "$run_dir/log" >&2
        die "could not rebase $branch; undo with --abort"
      fi
    fi
    git merge-base --is-ancestor "$onto" "$branch" \
      || die "$branch is not on top of $onto; undo with --abort and start again"
    sed '1d' "$run_dir/plan" > "$run_dir/plan.next"
    mv "$run_dir/plan.next" "$run_dir/plan"
  done
}

finish() {
  local open top parent branch failed=""
  open="$(cat "$run_dir/open")"
  top="$(printf '%s\n' "$open" | tail -n 1)"
  if [ -f "$run_dir/expected-tree" ] \
    && [ "$(git rev-parse "$top^{tree}")" != "$(cat "$run_dir/expected-tree")" ]; then
    git --no-pager diff --stat "$(cat "$run_dir/expected-tree")" "$top" >&2
    die "the content of $top changed although nothing below it did; undo with --abort"
  fi
  mv "$run_dir/tips" "$(dirname "$run_dir")/restack-previous-tips"
  parent="$(cat "$run_dir/parent")"
  rm -rf "$run_dir"

  echo
  echo "Stack (bottom first):"
  for branch in $open; do
    echo "  $branch  <-  $parent   ($(git rev-list --count "$parent..$branch") commits;$(git diff --shortstat "$parent" "$branch"))"
    parent="$branch"
  done
  for branch in $open; do
    if git rev-parse --verify --quiet "refs/remotes/origin/$branch" >/dev/null \
      && [ "$(git rev-parse "refs/remotes/origin/$branch")" != "$(tip "$branch")" ]; then
      echo "Differs from origin: $branch"
    fi
  done

  [ -n "$check" ] || return 0
  for branch in $open; do
    git switch --quiet "$branch"
    echo "Checking $branch: $check"
    sh -c "$check" || { failed="$branch"; break; }
  done
  if [ -n "$failed" ]; then
    echo "error: the check failed on $failed. The slice does not stand on its own; see the output above." >&2
    exit 4
  fi
}

case "$mode" in
  abort)
    [ -f "$run_dir/tips" ] || die "no restack of $change is in progress"
    if rebasing; then git rebase --abort; fi
    clean || die "the working tree has uncommitted changes; commit them or move them away first"
    original="$(cat "$run_dir/original")"
    git switch --quiet --detach
    while read -r branch sha; do git branch --quiet --force "$branch" "$sha"; done < "$run_dir/tips"
    rm -rf "$run_dir"
    echo "Every slice branch of $change is back to where it was"
    exit 0
    ;;
  continue)
    [ -f "$run_dir/tips" ] || die "no restack of $change is in progress"
    [ -f "$run_dir/plan" ] || die "the last run stopped before rebasing; undo it with --abort"
    original="$(cat "$run_dir/original")"
    if rebasing; then
      [ -z "$(git diff --name-only --diff-filter=U)" ] || stop_at_conflict "$(cat "$run_dir/current")"
      g rebase --continue >"$run_dir/log" 2>&1 || {
        rebasing && stop_at_conflict "$(cat "$run_dir/current")"
        cat "$run_dir/log" >&2
        die "could not continue the rebase; undo with --abort"
      }
    fi
    rebase_all
    finish
    exit 0
    ;;
esac

[ ! -e "$run_dir/tips" ] || die "a restack of $change is in progress; use --continue or --abort"
rebasing && die "a rebase is in progress in this checkout"
clean || die "the working tree has uncommitted changes; commit them first"
[ -z "$merged" ] || [ -n "$base" ] || die "--merged needs --base"
if [ -n "$base" ]; then
  git rev-parse --verify --quiet "$base^{commit}" >/dev/null || die "base '$base' not found"
fi

read_slices
branches="$(all_branches)"
[ -n "$branches" ] || die "none of the branches slices.md names for $change exists"
open=""
for b in $branches; do is_merged "$(number "$b")" || open="$open$b
"; done
open="$(printf '%s' "$open")"
[ -n "$open" ] || die "every slice is merged; nothing to restack"
lowest="$(printf '%s\n' "$open" | head -n 1)"
top="$(printf '%s\n' "$open" | tail -n 1)"

here="$(git rev-parse --show-toplevel)"
for b in $open; do
  other="$(git worktree list --porcelain \
    | awk -v ref="branch refs/heads/$b" -v here="$here" '/^worktree / { wt = substr($0, 10) } $0 == ref && wt != here { print wt }')"
  [ -z "$other" ] || die "$b is checked out in $other; switch that checkout to another branch first"
done

# "<branch> <fork>": the commit where each branch leaves the one below.
forks=""
below="$base"
for b in $branches; do
  if [ -n "$below" ]; then
    fork="$(git merge-base "$below" "$b")" || die "$b has no common commit with $below"
    [ -z "$(git rev-list --merges "$fork..$b")" ] || die "$b has merge commits"
    forks="$forks$b $fork
"
  fi
  below="$b"
done
fork_of() { printf '%s' "$forks" | awk -v b="$1" '$1 == b { print $2 }'; }
if [ -n "$merged" ] && [ "$(number "$lowest")" -gt 1 ] && [ "$lowest" = "$(printf '%s\n' "$branches" | head -n 1)" ]; then
  die "the branch of the slice below $lowest is gone; it is needed to find the commits of $lowest"
fi

mkdir -p "$run_dir"
current="$(git branch --show-current)"
if [ -n "$current" ]; then original="branch:$current"; else original="commit:$(git rev-parse HEAD)"; fi
echo "$original" > "$run_dir/original"
printf '%s\n' "$open" > "$run_dir/open"
echo "${base:-$(git rev-parse --short "$(fork_of "$lowest" | grep . || git rev-list --max-parents=0 "$lowest" | tail -n 1)")}" > "$run_dir/parent"
# The top keeps its content only if nothing below it, base included, is new to it.
below=""
in_place=1
[ -z "$base" ] || [ "$(fork_of "$lowest")" = "$(git rev-parse "$base^{commit}")" ] || in_place=0
for b in $open; do
  [ -z "$below" ] || [ "$(fork_of "$b")" = "$(tip "$below")" ] || in_place=0
  below="$b"
done
[ "$in_place" -eq 0 ] || git rev-parse "$top^{tree}" > "$run_dir/expected-tree"
for b in $open; do echo "$b $(tip "$b")"; done > "$run_dir/tips.next"
mv "$run_dir/tips.next" "$run_dir/tips"

# Moves fixes down.
for b in $open; do
  [ "$b" != "$lowest" ] || continue
  for c in $(git rev-list --reverse "$(fork_of "$b")..$b"); do
    s="$(git log -1 --format='%(trailers:key=Slice,valueonly)' "$c" | tr -d '[:space:]')"
    [[ "$s" =~ ^S[0-9]+$ ]] || continue
    [ "${s#S}" -lt "$(number "$b")" ] || continue
    case " $keep " in *" $c "*) continue ;; esac
    target="$(branch_of "${s#S}")"
    [ -n "$target" ] || die "commit $c names $s, which slices.md doesn't define; undo with --abort"
    if is_merged "${s#S}"; then target="$lowest"; fi
    [ "$target" != "$b" ] || continue
    [ -n "$(tip "$target")" ] || die "commit $c names $s, but there is no branch $target; undo with --abort"
    label="$(git log -1 --format='%h "%s"' "$c")"
    git switch --quiet "$target"
    if g cherry-pick "$c" >/dev/null 2>&1; then
      echo "Moved $label from $b to $target"
    else
      g cherry-pick --abort >/dev/null 2>&1 || git reset --quiet --merge
      echo "warning: $label does not apply on $target and stays in $b" >&2
    fi
  done
done

onto="$base"
for b in $open; do
  [ -z "$onto" ] || echo "$b $onto $(fork_of "$b")"
  onto="$b"
done > "$run_dir/plan.next"
mv "$run_dir/plan.next" "$run_dir/plan"

rebase_all
finish
