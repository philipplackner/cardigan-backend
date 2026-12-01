# Tasks

## 1. Config and shared helper

- [x] 1.1 Add the root `.jscpd.json` with the content from design.md (no `threshold`); verify `jscpd -c .jscpd.json --exit-code 42 .` at the repo root exits 0 and reports 0 clones
- [x] 1.2 Add `build-logic/convention/src/main/kotlin/ExecutableLookup.kt` with `findOnPath` and `ExecOperations.versionSucceeds`, and make `CoverageDiffTask.requireUv` use `versionSucceeds("uv")` with its message unchanged; verify `./gradlew -p build-logic :convention:compileKotlin` passes and `./gradlew coverageDiff -Pcoverage.modules=common` still runs (or, without uv, still fails with its own uv message)

## 2. Task and plugin

- [x] 2.1 Add `DuplicationCheckTask` in the default package as described in design.md (install check, fixed jscpd invocation with `-c` and `--exit-code 42`, exit-code mapping, guidance text word for word from the spec, `failOnFindings` input); verify `./gradlew -p build-logic :convention:compileKotlin` passes
- [x] 2.2 Add `DuplicationConventionPlugin` (root-only check, reads and validates `duplication.failOnFindings` with default `true`, registers `duplicationCheck` in group `verification` with `doNotTrackState`), register it as `cardigan.duplication` in `build-logic/convention/build.gradle.kts` and as `convention-duplication` in `gradle/libs.versions.toml`, apply it in the root `build.gradle.kts`; verify `./gradlew tasks --group verification` lists `duplicationCheck`
- [x] 2.3 Add `duplication.failOnFindings=true` to `gradle.properties`; verify `./gradlew duplicationCheck` on the current tree prints jscpd's summary with 0 clones, no guidance text, and succeeds

## 3. Manual verification of the spec scenarios

- [x] 3.1 Clones in both modes: temporarily lower `minTokens` in `.jscpd.json` to 50 (11 clones on the current tree); verify `./gradlew duplicationCheck` prints the clones followed by the guidance text and fails, and `./gradlew duplicationCheck -Pduplication.failOnFindings=false` prints the same and succeeds; run the warning-mode command twice in a row and verify jscpd runs both times (no UP-TO-DATE / FROM-CACHE); then revert the edit
- [x] 3.2 Ignored files: with `minTokens` still lowered, add the files of one reported clone to `"ignore"` and verify that clone is no longer reported; then revert the edit
- [x] 3.3 Errors fail in both modes: temporarily break `.jscpd.json` (invalid JSON), then temporarily rename it; verify both runs fail with `-Pduplication.failOnFindings=false` and show jscpd's error, then restore the file
- [x] 3.4 Install check: run with a PATH that has no jscpd (e.g. `env PATH=/usr/bin:/bin ./gradlew --no-daemon duplicationCheck`, with `JAVA_HOME` set) and verify it fails with the install message `curl -fsSL https://jscpd.dev/install.sh | bash`
- [x] 3.5 Invalid switch value: `./gradlew duplicationCheck -Pduplication.failOnFindings=maybe` fails with a message naming the property and its allowed values
- [x] 3.6 Stays on demand: `./gradlew build --dry-run` and `./gradlew staticAnalysis --dry-run` don't list `duplicationCheck`

## 4. Gates and commit

- [ ] 4.1 Run `./gradlew build`, `./gradlew ktlintCheck` and `./gradlew detekt`; all pass, and `git status` shows `.jscpd.json` with no leftover edits from group 3
- [x] 4.2 Commit `.jscpd.json`, build-logic, catalog, root build and `gradle.properties` as one commit, e.g. `build: add duplicationCheck task wrapping jscpd`; verify `git status` is clean for those files

## Workflow follow-up

- Archive the change after review, which creates `openspec/specs/duplication-check/spec.md`.
