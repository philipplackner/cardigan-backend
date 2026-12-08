#!/bin/sh
# prism-verify status — what would the push gate's coverage check say right now?
#
# READ-ONLY BY CONSTRUCTION, and that is the whole design:
#
#   * it renders a table and exits 0 no matter what it finds. It is not a
#     gate. It has no allow path, so there is nothing here to weaken and no
#     way to "pass" it.
#   * NO HOOK MAY CALL IT. A gate that consults a reporting script is a gate
#     whose verdict can be changed by editing the reporting script.
#   * it runs no build and no `coverage.produce`, and never records a
#     measurement. It reads prism.yml, the reports and the records.
#
# It does not drift from the gate because it asks the same question of the
# same code: lib/coverage.py's `table` renders, per module, the verdict the
# push gate acts on (`verdict`), with the module's coverage and floor:
#
#   MODULE   STATE       COVERAGE  FLOOR
#   :a       pass            91.2     80
#   :b       stale           40.0     80
#
# STATE is one of coverage.py's words: pass, low, stale, no-record, no-report,
# no-line-data, unreadable, not-checked, or `observe (<word>)` for a module
# whose coverage posture observes. Modules with no current result are listed
# after the table with the one command that refreshes them.
#
# Usage: sh .prism/verify/status.sh [module ...]
set -u

HOOK_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
# shellcheck disable=SC1091
. "$HOOK_DIR/lib/affected.sh"

prism_require_root
if [ "$?" -ne 0 ]; then
    printf 'prism-verify status: no usable repository root (PRISM_ROOT=[%s]).\n' \
        "$PRISM_ROOT"
    exit 0
fi

# coverage.py says why it has nothing to show (no prism.yml, no `coverage`
# section, an unknown module) on stderr; that sentence is the report then.
"$PRISM_PY" "$HOOK_DIR/lib/coverage.py" table --root "$PRISM_ROOT" "$@" 2>&1 || :

# Always. This script has no verdict to express through an exit status, and
# giving it one would be the first step towards something calling it as a gate.
exit 0
