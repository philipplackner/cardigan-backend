#!/bin/sh
# prism-verify scope — which modules does the current chunk of work touch?
#
# READ-ONLY BY CONSTRUCTION, on the same terms as status.sh:
#
#   * it reports and exits 0. It is not a gate, it has no allow path, and
#     there is nothing here to weaken.
#   * NO HOOK MAY CALL IT. A gate that derives its scope from a reporting
#     script is a gate whose scope can be changed by editing that script.
#     stop-gate.sh and push-gate.sh each derive their own, from the same
#     library functions this calls.
#   * it runs no step. It reads git and .prism/prism.yml (lib/gate.py scope);
#     the only command it may run is `modules.dependents`.
#
# Why it exists: a person or an agent asking "what will the gates check?"
# needs the same two lists the gates derive, and the only way to get them was
# to source lib/affected.sh and call the helpers by hand. That library is
# POSIX-sh code — `prism_with_dependents $modules` needs the caller to
# word-split an unquoted expansion, and zsh does not, so every caller outside
# `sh` had to wrap itself in a heredoc to work at all. status.sh already
# solved the same problem for coverage by being a script you call with plain
# arguments; this is that, for scope.
#
# Output is two labelled lines, space-separated, stable enough to grep:
#
#   MODULES :core:database :feature:login:data
#   SCOPE :app :core:database :feature:login:data :feature:login:presentation
#
# MODULES is what CHANGED — the right scope for coverage, since a module's
# number is a property of its own code. SCOPE is what the change REACHES,
# widened by `modules.dependents`: building only the changed modules proves
# nothing about the consumers a signature change just broke.
#
# Usage: sh .prism/verify/scope.sh [--base=<ref>]
set -u

HOOK_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
# shellcheck disable=SC1091
. "$HOOK_DIR/lib/affected.sh"

for arg in "$@"; do
    case "$arg" in
        --base=*) PRISM_BASE_BRANCH=${arg#--base=} ;;
        *)
            printf 'scope.sh: unrecognized argument [%s]\n' "$arg" >&2
            printf 'usage: sh scope.sh [--base=<ref>]\n' >&2
            exit 0
            ;;
    esac
done

if ! prism_require_root; then
    printf 'scope.sh: [%s] is not a git work tree; nothing to report.\n' "$PRISM_ROOT" >&2
    exit 0
fi
if [ -n "${PRISM_BASE_BRANCH:-}" ]; then
    export PRISM_BASE_BRANCH
fi
# Read-only: a failure is reported, and still exits 0.
"$PRISM_PY" "$PRISM_LIB_DIR/gate.py" scope --root "$PRISM_ROOT" || true
exit 0
