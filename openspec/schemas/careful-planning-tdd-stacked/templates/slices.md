# Slices: <change-id>

**Delivery**: <Single pull request | Stack of N pull requests> — <one-line reason>
**Base branch**: <exact name of the branch the finished change is merged into>

<!-- One section per slice, bottom of the stack first. S1 targets the base
     branch, every later slice targets the slice below it. For a single
     slice, keep only S1 and drop "Why separate" and the Shared files table. -->

## S1 — <title, as it will appear in the pull request>

- **Branch**: `<change-id>/<topic>`
- **Purpose**: <one sentence: what this pull request does>
- **Why separate**: <high risk | separate goal, too large to combine | foundation others build on>
- **Task groups**: <topics of the tasks.md groups this slice owns, e.g. "Setup", "Preferences storage">
- **Delivers**: <`capability` > requirement > scenario, one per line, or "none yet: foundation only">
- **Tests**: <C IDs; A IDs only on the slice with the acceptance-green task>
- **Paths**: <directories or files this slice owns>
- **Ships**: <unreachable until S<n> | behind flag `<name>` | user-visible>
- **Reviewer focus**: <the one question a reviewer should answer, e.g. "Is the migration backward compatible?">
- **Risk**: <low | medium | high> — <why, in a few words>
- **If it goes wrong**: <blast radius: who notices and how bad it is, one short sentence>
- **Undo**: <revert the pull request | can't be undone: what merging sets off>
- **Estimated size**: <~N changed lines, excluding generated files>

## S2 — <title>

- **Branch**: `<change-id>/<topic>`
- **Purpose**:
- **Why separate**:
- **Builds on**: S1 — <what it uses from S1>
- **Task groups**:
- **Delivers**:
- **Tests**:
- **Paths**:
- **Ships**:
- **Reviewer focus**:
- **Risk**:
- **If it goes wrong**:
- **Undo**:
- **Estimated size**:

## Shared files

<!-- Files more than one slice edits. A lower slice never adds an entry
     that only a higher slice needs. -->

| File | S1 adds | S2 adds |
|---|---|---|
| <path, e.g. app/src/main/.../AppModule.kt> | <e.g. repository binding> | <e.g. ViewModel binding> |
