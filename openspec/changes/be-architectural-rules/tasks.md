# Tasks

Every group ends with `./gradlew build` and `./gradlew konsist` passing, then a commit (CLAUDE.md git workflow). Planted violations are always reverted before committing.

## 1. Shared scope and source-set guards

- [x] 1.1 Add `CheckedSources` in `tooling/src/test/kotlin/com/plcoding/cardigan/tooling/konsist/` with the checked modules (`app`, `common`, `user`, `board`), per-source-set scopes and the expected scope pairs, as described in design.md; verify `./gradlew :tooling:compileTestKotlin` passes
- [x] 1.2 In `tooling/build.gradle.kts`, extend the `konsist` task: `checkedSources` input adds `app/src`, new `moduleFolders` input with every subproject's `src`, and system properties for the root folder and the subproject directories; verify `./gradlew konsist --dry-run` still lists only the konsist task and `./gradlew build --dry-run` doesn't run it
- [x] 1.3 Add `SourceSetTest` with the folder guard and the scope guard; verify `./gradlew konsist` passes, then temporarily rename `board/src/test/kotlin` (the folder guard fails naming `:board` and `src/test/kotlin`); temporarily move every file out of `user/src/test/kotlin` and leave only a `.gitkeep` (the folder guard reports nothing; only the scope guard fails, naming `:user` and `test`); temporarily rename `common/src/testFixtures` (the scope guard fails naming `:common` and `testFixtures`); revert each
- [x] 1.4 Commit, e.g. `build(tooling): add konsist source-set guards`

## 2. Domain allowlist

- [x] 2.1 Rewrite `tooling/.../konsist/DomainLayerTest.kt` as the allowlist from `specs/architecture-rules` using `CheckedSources`; verify `./gradlew konsist` passes, then plant each spec scenario one at a time (Spring import in board domain, `tools.jackson` in user domain model, user infra import in user domain, user domain import in board domain, `com.ibm.icu` in user domain) and see the run fail naming the file; revert each
- [x] 2.2 Delete `board/src/test/kotlin/com/plcoding/cardigan/board/domain/DomainLayerTest.kt` and `DomainImportsTest.kt`; verify `./gradlew :board:test` passes and no other file referenced them
- [x] 2.3 Fix any violation the allowlist finds in existing code, one commit per fix; verify `./gradlew konsist` passes
- [x] 2.4 Commit, e.g. `build(tooling): check domain imports against an allowlist`

## 3. Layer rules

- [x] 3.1 Add `LayerImportsTest` with the api rule and the service rule; verify `./gradlew konsist` passes, then plant a `BoardEntity` import in a board controller, a Spring Data import in user api, a `RestClient` import in board api, a user infra import in user service and a `BoardDto` import in board service, and see each fail naming the file; revert each
- [x] 3.2 Fix any violation found in existing code, one commit per fix; then commit, e.g. `build(tooling): check api and service layer imports`

## 4. DTO rules

- [x] 4.1 Add `DtoTest` with the shape, package-naming and placement checks; verify `./gradlew konsist` passes, then plant a plain `class BoardFilter` in board `api.dto`, a `data class BoardResponse` in board `api.dto` and a `data class BoardSummaryDto` in board `service`, and see each fail naming the class; confirm the private `LimitedRequest` and the abstract `PatchRequest` produce no finding; revert each
- [x] 4.2 Fix any violation found in existing code, one commit per fix; then commit, e.g. `build(tooling): check dto shape and naming`

## 5. Test-package rule

- [ ] 5.1 Add `TestPackageTest`; verify `./gradlew konsist` passes, then plant a `:board` test file in `com.plcoding.cardigan.board.services` and a `:user` test file in `com.plcoding.cardigan.board.service`, and see each fail naming the file; confirm the module root packages, `<module>.fake` and `:app` `testapi` produce no finding; revert each
- [ ] 5.2 Fix any violation found in existing code, one commit per fix; then commit, e.g. `build(tooling): check test packages exist in main`

## 6. Documentation

- [ ] 6.1 Update the Static analysis section of `CLAUDE.md`: replace the bullet on the domain Konsist check with a short list of the checks (domain allowlist, api and service imports, DTO shape and naming, test packages, source-set guards), state that the domain rule is enforced only by `./gradlew konsist`, and add an "Where does X go?" note that a new module needs `src/main/kotlin` and `src/test/kotlin` (with `.gitkeep` when empty); verify the text matches the spec and `./gradlew staticAnalysis` runs as documented
- [ ] 6.2 Commit, e.g. `docs: describe the konsist architecture checks`

## 7. Integration check

- [ ] 7.1 Run `./gradlew build`, `./gradlew staticAnalysis`, `./gradlew :tooling:test` and `./gradlew ktlintCheck`; all pass, `git status` is clean, and a second `./gradlew konsist` after touching a file in `app/src` runs the checks again instead of reporting UP-TO-DATE

## Workflow follow-up

- Archive the change after review, which creates `openspec/specs/architecture-rules/spec.md` and removes the domain requirement from `openspec/specs/static-analysis/spec.md`. Only when the user says so.
