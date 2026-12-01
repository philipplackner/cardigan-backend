# Design

## Context

- `:tooling` holds the Konsist checks in `src/test/kotlin/com/plcoding/cardigan/tooling/konsist/`. Today there is one, `DomainLayerTest`. It builds its scope with `Konsist.scopeFromModules("common", "user", "board")` and filters on `sourceSetName`.
- `tooling/build.gradle.kts` registers the `konsist` `Test` task. It uses a separate `konsistRuntimeClasspath` because Konsist breaks when it sees detekt's `kotlin-compiler` next to its own `kotlin-compiler-embeddable`. The task runs only when `konsist`, `:tooling:konsist` or `staticAnalysis` is requested. Its inputs are `common/src`, `user/src` and `board/src`.
- Konsist only sees files. It can't tell an empty folder from a missing one.
- `:board` has two hand-written tests in `board/src/test/kotlin/com/plcoding/cardigan/board/domain/` that read domain sources from disk. They run in every build.

The decisions are in decisions.md and the required behavior is in `specs/architecture-rules/spec.md`. This document only covers how.

## Goals / Non-Goals

**Goals:**
- One Konsist test class per rule group, all sharing one scope definition, so a check never builds its own module list.
- A violation message names the file or class, as Konsist's assertions already do.
- Every rule is checked once against a planted violation before it is committed.

**Non-Goals:**
- No change to how or when the `konsist` task runs, its classpath workaround, or `staticAnalysis`.
- No checks on `:tooling` sources except the source-folder guard.
- No detection of fully qualified references written without an import (see Risks).

## Decisions

### Shared scope in one place
A `CheckedSources` object in the `konsist` package holds the checked modules (`app`, `common`, `user`, `board`) and gives each check its scope: `Konsist.scopeFromModules(...)`, filtered by source set where a rule needs it (main + testFixtures for the domain rule, main for the layer and DTO rules, test + testFixtures for the test-package rule). It also holds the expected module and source-set pairs for the scope guard.
*Alternative*: each test builds its own scope, as `DomainLayerTest` does now. That leads to module lists drifting apart, which is exactly what the scope guard exists to catch.

### Test classes
- `DomainLayerTest`, rewritten: the allowlist rule. The allowed prefixes per file are `kotlin`, `java`, `com.plcoding.cardigan.<own module>.domain`, `com.plcoding.cardigan.common.domain`, plus `com.ibm.icu` when the module is `board`. The own module comes from the file's Konsist module name, not from its package.
- `LayerImportsTest`: the api rule and the service rule, one test each.
- `DtoTest`: DTO shape, DTO package naming, and placement of `*Dto` and `*Request` classes, one test each.
- `TestPackageTest`: the test-package rule. It builds the set of main packages per module from the scope and checks test and testFixtures files against it, with the three exemptions from the spec.
- `SourceSetTest`: the folder guard and the scope guard, one test each.

### Import matching
An import matches a prefix when its name equals the prefix or starts with `<prefix>.`. That keeps `javax.*` out of `java` and `com.plcoding.cardigan.boards` out of `...board`. Star imports are matched on the name without the trailing `.*`. Layer packages are found by package segment, under `com.plcoding.cardigan.<module>.<layer>`. This is the same as today's check, but anchored at the module root so a nested segment such as `api.dto.domain` can't match by accident.

### DTO shape and naming
These rules use top-level classes in main sources, through Konsist class declarations. "PatchRequest subclass" means the direct parent's name is `PatchRequest`. The placement rule skips private classes and the abstract `PatchRequest` itself, matched by its fully qualified name, so a future abstract `FooRequest` is not exempted silently.

### Source-folder guard reads the disk
Konsist can't see empty folders, so this test uses `java.nio.file`. The `konsist` task passes two system properties: the root project folder, and the project directories of every subproject (`rootProject.subprojects`), resolved when the task is configured. The test asserts `src/main/kotlin` and `src/test/kotlin` for each of them. A new module is covered automatically, and build-logic, an included build, is not a subproject. The assertion lists every missing pair in one message.
*Alternative*: a fixed module list in the test. A new module could then forget both its folders and the list entry.

### Task inputs
The `konsist` task's `checkedSources` input becomes `app/src`, `common/src`, `user/src` and `board/src`. A new input, `moduleFolders`, holds the `src` folder of every subproject, so creating or deleting a module's source folders makes the next requested run execute. The subproject directories passed as a system property also count as an input through the task's system properties.

### Removing the :board tests
`board/.../domain/DomainLayerTest.kt` and `DomainImportsTest.kt` are deleted. `:board` keeps many other test files, so its test source set stays non-empty.

### Order and commits
1. Shared scope and the scope and folder guards.
2. The domain allowlist, replacing the old check, together with removing the `:board` tests.
3. The layer rules.
4. The DTO rules.
5. The test-package rule.
6. CLAUDE.md.

Each step is verified with a planted violation, then committed once `./gradlew build` and `./gradlew konsist` pass. A fix to existing code found by a rule gets its own commit before the rule's commit.

## Risks / Trade-offs

- [Fully qualified references without an import bypass the import rules] → Accepted. Konsist import checks see only import directives; code review covers the rest. The detekt rule `NoMockingLibraries` has the same limit.
- [The domain rule is no longer in `build` or CI after the `:board` tests are removed] → Decided (D12). CLAUDE.md says the rule is enforced by `./gradlew konsist`.
- [Konsist 1.0.0-beta.1 API differs from older docs, for example module and source-set names on files] → The existing check already uses `sourceSetName` and `scopeFromModules`. New checks stick to the same API surface plus class declarations and parents. If a call is missing, use the file path instead.
- [Reading `rootProject.subprojects` while configuring `:tooling` is cross-project configuration] → Only project directories are read, no project state. This works with the current Gradle setup, which already reads `rootProject.layout` there.

## Migration Plan

Tooling only. Nothing is deployed and there is no rollback beyond reverting the commits.
