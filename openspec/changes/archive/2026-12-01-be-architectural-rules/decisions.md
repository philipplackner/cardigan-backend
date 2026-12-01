# Decisions: be-architectural-rules

Confirmed with Philipp Lackner on 2026-12-01 (through the orchestrator session cardiganapp-ab, together with mobile-architectural-rules and web-architectural-rules).

**Workflow**: Plain (careful-planning) — the change adds only Konsist checks in `:tooling` test sources, with no production behavior a new test could observe. Each check is verified once by planting a violation. Decided once for all three repos.

## Summary

Adds Konsist architecture checks to the backend, translated from the rule categories the user wrote for the mobile app. The checks cover domain dependencies (an allowlist), the `api` and `service` layers, DTO shape and naming, test packages, and two source-set guards. The MVI and typed-result rules are dropped because the backend has no counterpart. The checks run only through `./gradlew konsist` and `./gradlew staticAnalysis`. Any violation found in existing code is fixed in this change.

## Decisions

### D1 — Workflow
- **Question**: Test-first or plain?
- **Decision**: Plain. Each check is verified by planting a violation once and seeing `./gradlew konsist` fail.
- **Alternatives**: Test-first with fixture sources per rule.
- **Why**: Tooling-only code; decided "Plain everywhere" for all three repos.
- **Depends on**: —

### D2 — MVI contract rules
- **Question**: Do the three MVI rules (ViewModel has sibling State and Action, presentation state is an immutable data class, Screen composables take no ViewModel) apply to the backend?
- **Decision**: Dropped, all three.
- **Alternatives**: Invent a backend analogue.
- **Why**: No ViewModels, UI state or composables in a Spring MVC backend.
- **Depends on**: —

### D3 — Typed-result rule
- **Question**: What happens to "every repository function returns a typed result"?
- **Decision**: Dropped.
- **Alternatives**: Replace with "repository interfaces expose only domain types".
- **Why**: The backend has no Result type; failures are domain exceptions mapped centrally. D4 already keeps infra types out of repository interfaces.
- **Depends on**: —

### D4 — Domain dependencies
- **Question**: How strict is "domain packages depend on no framework"?
- **Decision**: An allowlist replaces the existing Spring/`jakarta.persistence` blocklist check. A file in a `domain` package (main and testFixtures sources) may import only `kotlin.*`, `java.*`, its own module's domain packages, `com.plcoding.cardigan.common.domain`, and `com.ibm.icu` in `:board` only.
- **Alternatives**: A wider blocklist; keep the current check.
- **Why**: Matches the layer table in CLAUDE.md; new libraries can't slip in.
- **Depends on**: —

### D5 — Layer check
- **Question**: How does "presentation never reaches the network or the DB" translate?
- **Decision**: `api` packages import no `infra` package and nothing from `jakarta.persistence`, Spring Data, JDBC, `RestClient` or `@HttpExchange`. `service` packages import no `infra` and no `api` package. Both rules check main sources only (confirmed with the user during apply, 2026-12-01: two `:board` integration tests in `service` wire `JpaColumnRepository`, `JpaLabelRepository` and `RequestValidator` into their test context).
- **Alternatives**: The full CLAUDE.md layer table with a PublicRoutes exception; `api` only.
- **Why**: User choice.
- **Depends on**: —

### D6 — DTO shape
- **Question**: How does "classes in a DTO package are serializable DTO data classes" translate?
- **Decision**: Every class in an `api.dto` package is a data class, an enum class, or a direct `PatchRequest` subclass. No serialization marker is checked.
- **Alternatives**: Data class or enum only, which would flag the PATCH requests.
- **Why**: Jackson needs no annotation; PATCH requests must extend `PatchRequest` per CLAUDE.md.
- **Depends on**: —

### D7 — DTO naming
- **Question**: How does "every DTO is named *Dto and lives in a DTO package" translate?
- **Decision**: Every class in an `api.dto` package ends in `Dto` or `Request`. Every public class named `*Dto` or `*Request` lives in an `api.dto` package, except the abstract `PatchRequest` base.
- **Alternatives**: `*Dto` only, which means renaming the request classes and so the OpenAPI schemas (breaking for clients).
- **Why**: Keeps the CLAUDE.md naming and the API contract.
- **Depends on**: —

### D8 — Test package
- **Question**: How is "a test sits in the same package as the code it exercises" checked?
- **Decision**: Every file in a test or testFixtures source set has a package that exists in the same module's main sources. Exempt: the module's root package, `<module>.fake`, and `com.plcoding.cardigan.testapi` in `:app`.
- **Alternatives**: Name-based (`FooTest` next to `Foo`); drop the rule.
- **Why**: Most backend tests are named after scenarios. Mobile chose name-based; the forms differ by user choice.
- **Depends on**: —

### D9 — Source-set folders
- **Question**: How does "every supported source set exists" translate, and which modules does it cover?
- **Decision**: Every Gradle module (`:app`, `:common`, `:user`, `:board`, `:tooling`) has `src/main/kotlin` and `src/test/kotlin` on disk. A source set counts as existing when its folder exists; a module without tests keeps the folder with a `.gitkeep`. build-logic is out.
- **Alternatives**: Application modules only; guard non-empty scope only; drop.
- **Why**: User's own answer: there must always be a main and a test source set, so no Gradle test run fails when one is missing, even in a module without tests. The folder rule was decided once with mobile; the module scope differs per repo.
- **Depends on**: —

### D10 — Scope files
- **Question**: Must the Konsist scope contain files from every source set in use?
- **Decision**: Yes. The check fails when any of these pairs has no Kotlin file in the scope: main and test of every checked module (D11), and testFixtures of `:common` and `:user`. The expected pairs are fixed in the check.
- **Alternatives**: No; only the folder guard.
- **Why**: A filtered check must never pass on an empty set. Same as mobile.
- **Depends on**: D9, D11

### D11 — Checked modules
- **Question**: Which modules do the Konsist checks read?
- **Decision**: `:app`, `:common`, `:user` and `:board`. `app/src` becomes an input of the `konsist` task.
- **Alternatives**: Keep the three modules checked today.
- **Why**: Every application module is covered.
- **Depends on**: —

### D12 — Hand-written domain tests in :board
- **Question**: What happens to `board/src/test/.../board/domain/DomainLayerTest.kt` and `DomainImportsTest.kt`?
- **Decision**: Removed. The domain rule is then enforced only by the on-demand `konsist` task, no longer by `build` or CI.
- **Alternatives**: Keep them.
- **Why**: One place for the rule.
- **Depends on**: D4

### D13 — Violations in existing code
- **Question**: If a check finds a violation during implementation, fix or report?
- **Decision**: Fix in this change, one commit per fix.
- **Alternatives**: Report only; exempt in the check.
- **Why**: Decided once for all three repos; `./gradlew konsist` must end clean.
- **Depends on**: —

### D14 — Unchanged setup
- **Question**: Do the run conditions or tooling change?
- **Decision**: No. The checks run only through `./gradlew konsist` and `./gradlew staticAnalysis`, never in `build`, `check`, `test` or CI. Konsist 1.0.0-beta.1 in `:tooling` test sources. CLAUDE.md's static-analysis notes are updated to list the checks.
- **Alternatives**: —
- **Why**: Carried over from be-detekt-konsist; confirmed with the summary.
- **Depends on**: —

## Facts

- No Result wrapper exists; domain repository interfaces return models, nullable models, lists, Boolean, Int or Unit — source: `user/.../domain/repository/*.kt`, `board/.../domain/repository/*.kt`
- `api/dto` holds data classes, enum classes (`LabelColorDto`, `RefreshTokenTransportDto`) and `PatchRequest` subclasses (`UpdateBoardRequest`, `UpdateColumnRequest`, `UpdateLabelRequest`) — source: `board/.../api/dto`, `user/.../api/dto`
- Outside `api.dto`, main code has only two classes ending in `Request`: the abstract `PatchRequest` and the private `LimitedRequest` inside `RequestSizeLimitFilter` — source: grep over `*/src/main`
- springdoc uses the class name as the OpenAPI schema name — source: `app/src/test/resources/openapi/openapi.json`
- The only third-party import in any domain package is `com.ibm.icu.lang.UCharacter` in `:board` — source: grep over domain packages
- `api` imports only api, service and domain packages; `service` imports only domain packages; `infra` imports `common.api.web` for PublicRoutes — source: grep over `*/src/main`
- Test packages missing from main are only module root packages, `<module>.fake` and `com.plcoding.cardigan.testapi` — source: package comparison over `*/src/test` and `*/src/testFixtures`
- Source sets: `:common` and `:user` main/test/testFixtures; `:board`, `:app` and `:tooling` main/test — source: `ls */src`
- The `konsist` task reads `common`, `user` and `board` sources as inputs; the existing check lives in `tooling/src/test/kotlin/com/plcoding/cardigan/tooling/konsist/DomainLayerTest.kt` — source: `tooling/build.gradle.kts`

## Out of scope

- The full CLAUDE.md layer table (infra → api, infra → service, ...)
- New detekt rules
- Renaming any class
- CI or build changes beyond the `konsist` task inputs

## Deferred

None.
