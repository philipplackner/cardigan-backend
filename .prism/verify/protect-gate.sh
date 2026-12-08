#!/bin/sh
# PreToolUse(Bash) hook -- the `protect` gate: ask before a shell command
# writes a protected file (`protect:` in .prism/prism.yml, prism.yml itself,
# and every step's baseline files).
#
# CLAUDE CODE ONLY. Its `permissions.ask: ["Edit(...)"]` rules cover the Edit
# and Write tools, and nothing else: `sed -i`, `echo >` and `tee` reach the file
# without them. A PreToolUse hook answering `permissionDecision: "ask"` is
# honoured, so this prints that document (lib/permissions.py check-bash decides)
# and the dispatcher passes it through to Claude Code unchanged. No other
# harness registers this gate; see lib/permissions.py for why.
#
# ALWAYS EXIT 0, and print nothing when unsure. This runs before EVERY shell
# command the agent issues, `ls` included. A check that cannot run must not
# become a wall: asking is an extra question, never a verdict, and the push
# gate is the line that holds. A script that computes the path it writes
# cannot be seen here at all; prism-doctor (D17) says so.
set -u

HOOK_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
# shellcheck disable=SC1091
. "$HOOK_DIR/lib/affected.sh" 2>/dev/null || exit 0

prism_require_root || exit 0

"$PRISM_PY" "$HOOK_DIR/lib/permissions.py" check-bash --root "$PRISM_ROOT" 2>/dev/null
exit 0
