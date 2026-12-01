# Decisions: be-duplication-check

Confirmed with Philipp Lackner on 2026-12-01.

## Summary

Ports the mobile change `add-duplication-check` (CardiganApp, archived 2026-12-01) to the backend, working identically. Adds an on-demand Gradle task `duplicationCheck` that wraps the jscpd CLI installed on the machine. It checks that jscpd is usable, runs it at the project root with the root `.jscpd.json`, and on clones prints jscpd's report followed by guidance for an agent on how to triage each clone. Clones fail the task by default; a Gradle property downgrades them to warnings. jscpd errors always fail.

## Decisions

### D1 — Workflow
- **Question**: Test-first or plain workflow?
- **Decision**: Plain (`careful-planning` schema), although the backend's default schema is `careful-planning-tdd`.
- **Alternatives**: Test-first for the pure parts (message text, mode decision, jscpd lookup).
- **Why**: Tooling around an external CLI; nothing worth a blind test plan. Same as mobile, and the `careful-planning-tdd` schema is only for production code with behavior a test can observe.
- **Depends on**: —

### D2 — Task name
- **Question**: What is the Gradle task called?
- **Decision**: `duplicationCheck`.
- **Alternatives**: `jscpd`, `cpd`.
- **Why**: Names what it checks, not the tool; matches `ktlintCheck`. Same as mobile.
- **Depends on**: —

### D3 — Plugin home and name
- **Question**: Where in build-logic does the task live, and what is the plugin called?
- **Decision**: A new root convention plugin `DuplicationConventionPlugin` with id `cardigan.duplication` and a `DuplicationCheckTask` class, both in the default package like the other backend plugins. Registered in `build-logic/convention/build.gradle.kts` and as `convention-duplication` in `gradle/libs.versions.toml`, applied in the root `build.gradle.kts`. The plugin fails when applied to a project other than the root.
- **Alternatives**: `cardigan.duplication.report` (`DuplicationReportConventionPlugin`); registering the task inside the static analysis setup.
- **Why**: Matches the backend's naming (`cardigan.ktlint`); the `.report` suffix would suggest a report the task doesn't write. A separate plugin keeps static analysis untouched, as on mobile.
- **Depends on**: D7

### D4 — Install check
- **Question**: What counts as "jscpd is installed and usable"?
- **Decision**: jscpd is found on the PATH and `jscpd --version` exits 0. Any version. Otherwise the task fails with a message that it needs jscpd and how to install it: `curl -fsSL https://jscpd.dev/install.sh | bash`.
- **Alternatives**: Also require a minimum version; PATH lookup only.
- **Why**: Same as mobile. The installed jscpd is a native binary, not the npm package.
- **Depends on**: —

### D5 — Fixed invocation
- **Question**: How is jscpd invoked?
- **Decision**: Always at the project root with the root config passed explicitly: `jscpd -c <root>/.jscpd.json --exit-code 42 <root>`. No pass-through of extra arguments.
- **Alternatives**: Let jscpd discover the config itself; allow extra args.
- **Why**: Passing `-c` explicitly makes a broken or missing config fail instead of being silently ignored. `--exit-code` gives clones their own exit code. Same as mobile.
- **Depends on**: D8

### D6 — Warning/error switch
- **Question**: How is the switch set?
- **Decision**: Gradle property `duplication.failOnFindings`, set to `true` in `gradle.properties`, overridable per run with `-Pduplication.failOnFindings=false`. `true`: clones fail the task. `false`: clones are printed with the guidance and the task succeeds. Missing means `true`; any value other than `true`/`false` (case and surrounding whitespace ignored) fails with a message naming the property and its allowed values.
- **Alternatives**: A constant in build-logic.
- **Why**: Matches how the other tools take options (`-Pcoverage.minLine`, `-Pmutation.minScore`). Same as mobile.
- **Depends on**: —

### D7 — When it runs
- **Question**: Where does the task run?
- **Decision**: On demand only. Not part of `build`, `check`, `staticAnalysis` or CI, and not a commit gate.
- **Alternatives**: Also in `staticAnalysis`; a commit gate.
- **Why**: Same as every other analysis tool here and on mobile.
- **Depends on**: —

### D8 — jscpd errors
- **Question**: In warning mode, does a jscpd failure that isn't about clones still fail the task?
- **Decision**: Yes. Only clone findings are downgraded; any other non-zero exit (broken or missing config, crash) fails the task in both modes.
- **Alternatives**: Warning mode never fails.
- **Why**: Same as mobile.
- **Depends on**: D6

### D9 — Config file
- **Question**: What does the backend's `.jscpd.json` contain?
- **Decision**: A new root `.jscpd.json`, identical to mobile's: path `.`, format `kotlin`, ignore `**/build/**`, `**/generated/**`, `**/*.gradle.kts`, ignore patterns for `import` and `package` lines, `minTokens` 120, `minLines` 5, mode `mild`, `gitignore` true, reporter `console`. No `threshold` entry; the task passes `--exit-code`.
- **Alternatives**: Also ignore `**/src/test/**` and `**/src/testFixtures/**`.
- **Why**: Nothing backend-specific needs excluding today (0 clones). A `threshold` in the config would override `--exit-code` and make clones look like errors.
- **Depends on**: D8

### D10 — Guidance message
- **Question**: What does the task print when there are clones?
- **Decision**: jscpd's own console output, then this text. Only the last two sentences differ from mobile:

  > jscpd found duplicated code. Check each clone above and decide:
  > 1. Real duplication: a code smell or architectural problem. A future change to this code would have to be made in every copy, and someone would have to remember all of them. Remove it: extract the shared code and use it from every place.
  > 2. Intentional duplication: the copies only look alike and are expected to change independently. Only treat a clone as intentional once you and the user agree on it, or you are certain and say so in your summary. Then add the files of every copy to the "ignore" list in .jscpd.json so jscpd skips them from now on, and state why the duplication is intentional in your summary and in the commit message.
  > Before writing a new helper, look for existing utilities and shared files in the project that already cover this code, and use them instead. Shared code lives in :common, test helpers that several modules use live in :common testFixtures, and shared build code lives in build-logic. Code that a second module needs moves to :common instead of being copied.

- **Alternatives**: Name only `:common` ("Shared code lives in :common. Code that a second module needs moves to :common instead of being copied.").
- **Why**: Matches CLAUDE.md: business modules share only `:common`, shared fakes go to `:common` test fixtures, build code lives in build-logic.
- **Depends on**: D11

### D11 — Recording intentional clones
- **Question**: How is an intentional clone recorded so jscpd ignores it later?
- **Decision**: Add the files of every copy to the `"ignore"` list in `.jscpd.json`. No inline `jscpd:ignore` markers, no baseline file.
- **Alternatives**: Inline markers with a reason; a committed baseline.
- **Why**: Same as mobile.
- **Depends on**: —

### D12 — Spec and docs
- **Question**: Where are the requirements specified, and is the task documented in CLAUDE.md or AGENTS.md?
- **Decision**: New spec capability `duplication-check`. No CLAUDE.md or AGENTS.md changes.
- **Alternatives**: Document the command and switch next to the other on-demand tools.
- **Why**: Same as mobile.
- **Depends on**: —

### D13 — Up-to-date behavior
- **Question**: Can the task be up to date or cached?
- **Decision**: No. It runs jscpd on every invocation.
- **Alternatives**: —
- **Why**: Same as mobile.
- **Depends on**: —

### D14 — Shared executable helpers
- **Question**: Mobile moved `findOnPath` out of `CoverageDiffTask` into a shared file. The backend `CoverageDiffTask` has no `findOnPath`, but runs the same "`<tool> --version` exits 0" check for `uv`. How is that handled?
- **Decision**: A new `ExecutableLookup.kt` in build-logic holds `findOnPath` (as on mobile) and a shared check that a command's `--version` exits 0. `CoverageDiffTask.requireUv` uses that check, with its message unchanged; `DuplicationCheckTask` uses both.
- **Alternatives**: Add only `findOnPath` and leave `CoverageDiffTask` untouched, keeping two similar version checks.
- **Why**: Avoids exactly the kind of duplication this task asks agents to remove.
- **Depends on**: D4

## Facts

- The mobile change and its implementation (commit `fb2e105` in CardiganApp: `DuplicationRootConventionPlugin.kt`, `DuplicationCheckTask.kt`, `ExecutableLookup.kt`) are the reference — source: `/Users/philipplackner/AndroidStudioProjects/CardiganApp/openspec/changes/archive/2026-12-01-add-duplication-check`, `git show --stat fb2e105`
- jscpd 5.4.3 is installed at `~/.local/bin/jscpd` — source: `which jscpd`, `jscpd --version`
- With the mobile config (no threshold) jscpd analyzes 229 Kotlin files in this repo, finds 0 clones and exits 0 with `--exit-code 42` — source: jscpd run against the repo root with a scratchpad copy of the config
- From mobile testing: `"threshold": 0` in the config overrides `--exit-code` (clones exit 1); a config passed with `-c` that is missing or broken exits 1, while a broken auto-discovered config is silently ignored — source: mobile decisions.md, Facts
- The backend has no `.jscpd.json` — source: `ls -a` at the repo root
- Backend convention plugins sit in the default package of `build-logic/convention/src/main/kotlin/`, ids `cardigan.<name>`, catalog aliases `convention-<name>` — source: `build-logic/convention/build.gradle.kts`, `gradle/libs.versions.toml`
- `CoverageDiffTask.requireUv` runs `uv --version` with output captured, `isIgnoreExitValue = true`, treats any exception as unusable, and fails with "`uv` is required for coverageDiff: https://docs.astral.sh/uv/" — source: `build-logic/convention/src/main/kotlin/CoverageDiffTask.kt`
- The configuration cache is on — source: `gradle.properties`
- Analysis tasks use the group `verification` — source: root `build.gradle.kts`

## Out of scope

- Tests for the task
- A minimum or pinned jscpd version
- CLAUDE.md and AGENTS.md documentation
- Inclusion in `build`, `check`, `staticAnalysis`, CI or commit gates
- Pass-through of extra jscpd arguments

## Deferred

None.
