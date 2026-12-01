# Proposal: be-architectural-rules

## Why

The backend's architecture rules (layer boundaries, DTO conventions, test layout) live only in CLAUDE.md and code review. The one Konsist check today covers only Spring and JPA imports in domain packages. The user wrote a set of rule categories for the mobile app and wants the backend to get the same checks where the concept exists here, so violations are found by a command instead of by reading code.

## What Changes

- Adds Konsist checks to `:tooling`, run by the existing `./gradlew konsist` and `./gradlew staticAnalysis`:
  - Domain packages import only an allowlist: `kotlin.*`, `java.*`, their own module's domain packages, `common.domain`, and ICU4J in `:board`. This replaces the existing Spring/`jakarta.persistence` check.
  - `api` packages import no `infra` package and no persistence or HTTP-client API. `service` packages import no `infra` and no `api` package.
  - Every class in an `api.dto` package is a data class, an enum class or a `PatchRequest` subclass, and is named `*Dto` or `*Request`. Public `*Dto` and `*Request` classes live in an `api.dto` package.
  - Every test and testFixtures file's package exists in its module's main sources, except documented test-only packages.
  - Every Gradle module has `src/main/kotlin` and `src/test/kotlin` folders, and the Konsist scope contains files for every source set the checks read.
- The checks read `:app` too, besides `:common`, `:user` and `:board`.
- Removes the hand-written domain-import tests in `:board` (`DomainLayerTest`, `DomainImportsTest`). After this, `./gradlew build` and CI no longer enforce the domain rule; only the on-demand `konsist` task does.
- Fixes any violation the new checks find in existing code.
- Updates CLAUDE.md's static-analysis notes.
- Not carried over from mobile: the MVI rules and the typed-result rule, which have no backend counterpart.

No API, behavior or database change. Nothing is breaking for clients.

## Capabilities

### New Capabilities
- `architecture-rules`: the Konsist rule policy for the backend: which architecture rules exist, what each one allows and which modules and source sets they cover.

### Modified Capabilities
- `static-analysis`: the requirement "Domain packages are checked for framework imports" is removed. Its rule moves, as an allowlist, to `architecture-rules`.

## Shared specs

This change implements no shared-spec requirement and depends on none. It renames no class, so the OpenAPI schema names under `api-conventions` stay as they are.

## Impact

- `tooling/src/test/kotlin/com/plcoding/cardigan/tooling/konsist/`: new check classes; `DomainLayerTest.kt` is replaced.
- `tooling/build.gradle.kts`: `app/src` and the module folders become inputs of the `konsist` task.
- `board/src/test/kotlin/com/plcoding/cardigan/board/domain/DomainLayerTest.kt` and `DomainImportsTest.kt`: deleted.
- `CLAUDE.md`: Static analysis section.
- No new dependency. Konsist 1.0.0-beta.1 is already in the version catalog.
- Cross-repo: mobile-architectural-rules and web-architectural-rules implement the same categories in their repos. No code or contract dependency between them.
