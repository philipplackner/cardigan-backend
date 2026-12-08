# PRISM on Claude Code

> Generated from `core/adapters/harnesses.json` by a tool in the framework
> repository, `tools/adapter-readmes.py`, which is not part of an install.
> Edit the manifest, not this file.

**Tier 1.** Registration: `.claude/settings.json`

## What fires, and when

PRISM checks each file as you write it, checks each git commit Claude Code makes when the repository gives commits steps, verifies the work before Claude Code finishes its turn, and blocks the git push Claude Code runs.

| Gate | When |
|---|---|
| edit: the `gates.edit` steps for the file | after each file write |
| turn: the `gates.turn` steps | at turn end |
| subagent: the per-module `gates.turn` steps | at each subagent boundary |
| commit: the `gates.commit` steps, on the files the commit will hold | before `git commit`, when `gates.commit` has steps |
| push: the `gates.push` steps, then coverage | before `git push` |
| protect: asks before a shell command writes a protected file (edits ask through `permissions.ask`) | before each shell command |

Every one of them runs through `.prism/adapters/lib/prism-hook`, which is the
only entry point this registration names. The gates themselves know nothing
about Claude Code; the dispatcher translates this harness's event shape into the one
the engine reads.

## What is not gated

These hooks are the whole of the enforcement, and they only fire while Claude Code
is running. **A push from a terminal is not verified.** PRISM installs no git
hook, so nothing stands between `git push` typed by hand and the remote.

That is deliberate. The gates exist to stop unverified agent work reaching a
remote; a person pushing their own work is trusted to decide when, and
`./prism run push` plus `./prism status` are there for anyone who wants to look
first.

## Report-only, and what it does not change

An install may record the findings that already existed in
each tool's own baseline file, so that adopting PRISM does not begin with a failing
build. **The same hooks fire and the same gates run.** What changes is that
findings recorded at install are not reported — and a *new* violation of the
same rule still is.

Working that list down is what `.claude/skills/prism-burndown/SKILL.md` is for; `prism-doctor` counts what
is left, and reports when there is nothing.
