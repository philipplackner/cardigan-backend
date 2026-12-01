# Design

## Context

See proposal.md for the motivation and decisions.md for the settled choices (D1–D14). The mobile implementation (CardiganApp commit `fb2e105`: `DuplicationRootConventionPlugin.kt`, `DuplicationCheckTask.kt`, `ExecutableLookup.kt`) is the reference; this design ports it and names only what differs. Relevant current state:

- Backend convention plugins and tasks sit in the default package of `build-logic/convention/src/main/kotlin/`. Each is registered in `gradlePlugin.plugins` of `build-logic/convention/build.gradle.kts` with an id `cardigan.<name>`, listed in `gradle/libs.versions.toml` as `convention-<name>`, and root plugins are applied in the root `build.gradle.kts`.
- `CoverageDiffTask.requireUv` runs `uv --version` through the injected `ExecOperations` with output captured and `isIgnoreExitValue = true`, treats a process that can't start as unusable, and throws a `GradleException` with its install link. There is no PATH lookup.
- The configuration cache is on, so the task can't touch `Project` at execution time.
- There is no `.jscpd.json` in the repo.
- jscpd 5.4.3 behavior (tested on mobile): `--exit-code <n>` makes clones exit with `n`; `"threshold": 0` in the config overrides that with exit 1; a config passed with `-c` that is missing or broken exits 1.
- build-logic runs ktlint and detekt on itself (`./gradlew ktlintCheck`, `./gradlew detekt`), and `./gradlew -p build-logic test` runs its unit tests.

## Goals / Non-Goals

**Goals:**
- A small, configuration-cache-safe task that runs jscpd exactly one way and maps its exit code to pass, warn or fail, with the same behavior as the mobile task.

**Non-Goals:**
- Parsing jscpd's report. The task shows jscpd's own console output and only looks at the exit code.
- Validating `.jscpd.json` itself. jscpd does that when it gets `-c`.
- Tests for the task (out of scope in decisions.md).

## Decisions

### Plugin and task

`DuplicationConventionPlugin` (default package) checks it is applied to the root project (`check(this == rootProject) { "cardigan.duplication must be applied to the root project" }`, like `KoverReportConventionPlugin`) and registers `duplicationCheck` of type `DuplicationCheckTask` in group `verification` with a description. Plugin id `cardigan.duplication`, registration name `duplication`, catalog alias `convention-duplication`, applied in the root `build.gradle.kts` as `alias(libs.plugins.convention.duplication)` (D3). It is not wired into `staticAnalysis`, `check` or any other task (D7).

`DuplicationCheckTask` (default package) is abstract, annotated `@DisableCachingByDefault`, gets `ExecOperations` injected, and has:
- `projectDir: DirectoryProperty` (`@Internal`), set to the root project directory.
- `failOnFindings: Property<Boolean>` (`@Input`).

The plugin calls `doNotTrackState(...)` with a reason, so the task is never up to date and never cached (D13). Same shape as mobile; only the package and plugin name differ.

### Reading the switch

The plugin maps `providers.gradleProperty("duplication.failOnFindings")` lazily: missing → `true`; `true`/`false` after `trim().lowercase()` → that value; anything else → `GradleException("duplication.failOnFindings must be 'true' or 'false', got '<raw>'.")`. `gradle.properties` gets `duplication.failOnFindings=true` (D6).

### Execution

1. Look up `jscpd` with `findOnPath`. Missing → `GradleException` with the install message (D4): it needs jscpd on the PATH of the process running Gradle, `jscpd --version` must succeed, and the install command `curl -fsSL https://jscpd.dev/install.sh | bash`.
2. Run the found executable's `--version` through the shared version check. Not zero, or the process can't start → the same `GradleException`.
3. Run `<jscpd> -c <root>/.jscpd.json --exit-code 42 <root>` with working directory `<root>`, output streamed to the build output, `isIgnoreExitValue = true` (D5).
4. Map the exit code:
   - `0` → success, nothing else printed.
   - `42` → print the guidance text (D10) with `logger.warn`, which shows at Gradle's default log level. Then `failOnFindings == true` → throw `GradleException("duplicationCheck found duplicated code. See the clones and guidance above.")`; `false` → succeed.
   - anything else → throw `GradleException("jscpd failed with exit code <n>. Its output is above.")`, in both modes (D8).

The clone exit code is a named constant. 42 instead of 1 because 1 is jscpd's generic error code; 42 is not a code jscpd or the Rust runtime uses (a panic exits with 101). A one-line comment says so, as on mobile.

The guidance text is one constant string in the task file, word for word as in the spec. It is printed after jscpd's report, so the reader sees the clones first.

### Shared executable helpers

New `build-logic/convention/src/main/kotlin/ExecutableLookup.kt` with two `internal` top-level functions (D14):
- `findOnPath(executable: String): File?`: the first executable file of that name in a `PATH` directory, copied from mobile.
- `ExecOperations.versionSucceeds(executable: String): Boolean`: runs `<executable> --version` with stdout and stderr captured and `isIgnoreExitValue = true`, returns whether it exited 0, and returns `false` when the process can't start.

`CoverageDiffTask.requireUv` becomes `if (!execOperations.versionSucceeds("uv")) throw GradleException(<unchanged message>)`. Its behavior and message stay the same. `DuplicationCheckTask` calls `versionSucceeds` with the absolute path from `findOnPath`, so the checked binary is the one that runs.

Alternative: copy mobile's private `isUsable` into the new task and leave `CoverageDiffTask` alone. Rejected in D14, because it keeps two copies of the same check.

The exception caught for "can't start" keeps `requireUv`'s current behavior. If detekt reports the broad catch in the moved code, narrow it to the exception Gradle throws when the process can't start (mobile catches `ProcessExecutionException`) rather than suppressing the finding.

### Config file

New root `.jscpd.json`, the same content as mobile's (D9):

```json
{
  "path": ["."],
  "format": ["kotlin"],
  "ignore": [
    "**/build/**",
    "**/generated/**",
    "**/*.gradle.kts"
  ],
  "ignorePattern": [
    "(?m)^\\s*import\\s.*$",
    "(?m)^\\s*package\\s.*$"
  ],
  "minTokens": 120,
  "minLines": 5,
  "mode": "mild",
  "gitignore": true,
  "reporters": ["console"]
}
```

No `threshold` entry. `"reporters": ["console"]` is the output the task streams.

## Risks / Trade-offs

- [The Gradle daemon started from IntelliJ may have a different PATH than the terminal, e.g. without `~/.local/bin`] → The install message says jscpd must be on the PATH of the process running Gradle, so running from the terminal or restarting the IDE from a shell that has it is the fix. No extra lookup locations (D4 is PATH only).
- [A jscpd release changes exit codes or the `-c` / `--exit-code` options] → Any unexpected exit code fails the task with jscpd's own output visible, so a change shows up as a failure, not as a silent pass. No version pinning (out of scope).
- [Ignoring whole files in `.jscpd.json` for an intentional clone also hides future, unrelated clones in those files] → Accepted in D11.
- [The refactor of `requireUv` changes `coverageDiff`] → The check and message stay the same; task 1.2 runs `coverageDiff` to confirm.

## Migration Plan

None. New on-demand task and config file; nothing existing changes behavior. Rollback is reverting the commit.
