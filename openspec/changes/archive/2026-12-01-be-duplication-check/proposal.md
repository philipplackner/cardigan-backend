# Proposal

## Why

Duplicated code means a later change has to be made in every copy, and someone has to remember all of them. The mobile repo already has a `duplicationCheck` command that runs jscpd and tells an agent what to do with the findings. The backend has neither the command nor a jscpd config, so agents here have no way to find clones the same way.

## What Changes

- New on-demand Gradle task `./gradlew duplicationCheck` that wraps the jscpd CLI installed on the machine, working the same as on mobile. jscpd is not added as a dependency.
- The task first checks that jscpd is on the PATH and `jscpd --version` succeeds. If not, it fails and says how to install jscpd.
- It always runs jscpd at the project root with the root `.jscpd.json`, with no extra arguments.
- On clones it prints jscpd's report, then guidance for an agent: decide per clone whether it is real duplication (remove it) or intentional (record it in the `.jscpd.json` ignore list, with a reason), and reuse existing shared code in `:common`, its test fixtures and build-logic.
- Clones fail the task by default. The Gradle property `duplication.failOnFindings` (default `true` in `gradle.properties`) switches them to warnings. jscpd errors always fail.
- New root `.jscpd.json` with the same settings as mobile, with no `threshold` entry, so clone findings get their own exit code.
- The "`<tool> --version` exits 0" check that `coverageDiff` runs for `uv` becomes a shared build-logic helper that both tasks use. `coverageDiff` behaves as before.

## Capabilities

### New Capabilities
- `duplication-check`: the on-demand duplication check command, its install check, its fail/warn switch, and the guidance it prints on findings.

### Modified Capabilities

None.

## Shared specs

This change is backend build tooling. It implements and depends on no requirement of the `cardigan-shared-specs` reference. The mobile app has the same command (`add-duplication-check`) and the web client an npm script with the same guidance wording, except for the sentence that names where shared code lives.

## Impact

- `build-logic`: a new root convention plugin `cardigan.duplication` and its task, a shared helper file, and a small refactor of `CoverageDiffTask`. Registered in `build-logic/convention/build.gradle.kts` and `gradle/libs.versions.toml`, applied in the root `build.gradle.kts`.
- `gradle.properties`: new `duplication.failOnFindings=true`.
- `.jscpd.json`: new file at the repo root.
- Needs jscpd installed locally to run the task. No effect on `build`, `check`, `staticAnalysis`, CI or application code. No API change.
