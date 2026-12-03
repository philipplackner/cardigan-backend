# Tasks

## 1. Verify detekt config features

- [x] 1.1 With a throwaway config and sample files in the scratchpad, run detekt 2.0.0-alpha.6 and settle the two Deferred points in decisions.md. (a) Can one built-in rule be configured twice with different `includes`/`excludes` (rule instances), and which id does `@Suppress` take for an instance? (b) Does `ForbiddenImport`'s `allowedImports` exempt `com.fasterxml.jackson.annotation.*` from a `com.fasterxml.jackson.*` ban? Record the result under Facts in decisions.md. If (a) fails, use the fallback from design decision 1; if (b) fails, use the fallback from design decision 5. Verify with the detekt output for each sample.

## 2. Awaitility

- [x] 2.1 Add `awaitility = { module = "org.awaitility:awaitility" }` to `gradle/libs.versions.toml` (version from the Spring Boot BOM) and `testImplementation(libs.awaitility)` to `user/build.gradle.kts`. Verify with `./gradlew :user:dependencies --configuration testRuntimeClasspath` showing `org.awaitility:awaitility`.

## 3. Fix existing findings

- [x] 3.1 Replace the 9 `runCatching` uses in `AuthServiceRegisterLoginTest`, `AuthServiceIntegrationTest`, `BoardIntegrationTest` and `LabelServiceIntegrationTest` as design decision 8 describes (AssertK `assertFailure`, or `try`/`catch` of the expected exception). Replace the `kotlin.Result` helpers with the test-only `Outcome<T>` type from the same decision, including their callers in `BoardConcurrencyIntegrationTest`. Verify with `./gradlew :user:test :board:test` passing and `grep -rnE 'runCatching|Result<' */src/test` finding nothing.
- [x] 3.2 Give `JwtSecretStartupTest` a fixed clock at a hard-coded instant instead of `Clock.systemUTC()`. Verify with `./gradlew :common:test` passing.
- [x] 3.3 Move `BcryptPasswordHasherTest`'s `awaitRunning` poll and 200 ms hold to Awaitility (design decision 8), keeping every assertion. Verify with `./gradlew :user:test` passing and no `Thread.sleep` left in `*/src/test`.
- [x] 3.4 Run `./gradlew build` and commit the test fixes and the dependency (`test: ...` / `build: ...` commits per CLAUDE.md).

## 4. Built-in rules in the shared config

- [x] 4.1 Add the `ForbiddenMethodCall`, `ForbiddenImport` and `ForbiddenAnnotation` entries and scopes to `config/detekt/detekt.yml` as design decisions 1–5 and 7 describe. Every entry gets a `reason` that names the replacement. Make sure build-logic's detekt run still accepts the config. Verify by running detekt on scratchpad samples for every scenario of the spec requirements "Console output is flagged" through "Direct Unicode normalization is flagged outside common", except the `kotlin.Result` requirement: each expected finding appears, and each "no finding" scenario stays clean.
- [x] 4.2 Add the agreed suppressions with a one-line why comment (design decision 8): `ApplicationConfig.clock()`, `ApplicationConfigTest` "follows the system time", `JwtTokenTest`'s `Date` values, `ValidatorsTest.LegacyRequest`. Verify with the scenarios of "Agreed exceptions are suppressed at the narrowest declaration" on samples, and with `./gradlew detekt` reporting no finding from these rules (findings of default rules may remain).
- [x] 4.3 Run `./gradlew build` and commit (`build(detekt): ...`).

## 5. NoKotlinResult rule

- [x] 5.1 Add `NoKotlinResult` to `tooling/src/main/kotlin/com/plcoding/cardigan/tooling/detekt/` and register it in `CardiganRuleSetProvider` (design decision 6). It uses the Analysis API, reports type references resolving to `kotlin.Result` and calls to `Result.success`/`Result.failure`, and is off unless configured. Unit tests in `tooling/src/test` cover the scenarios of "kotlin.Result is flagged", and `CardiganRuleSetProviderTest` lists the new rule. Verify with `./gradlew :tooling:test` passing.
- [x] 5.2 Activate `cardigan.NoKotlinResult` in `config/detekt/detekt.yml` for all sources. Verify with a scratchpad sample reported through the shared config, and `./gradlew detekt` reporting no `NoKotlinResult` finding.
- [x] 5.3 Run `./gradlew build` and commit (`feat(tooling): ...`).

## 6. Docs

- [x] 6.1 In AGENTS.md under Static analysis, list the utility rules with their replacement and scope (all sources / tests only / main outside `:common`), the suppression convention (`@Suppress` on the smallest declaration plus a why comment), and `cardigan:NoKotlinResult` next to `cardigan:NoMockingLibraries`. Follow the no-run-time-claims rule. Verify by reading it against the spec delta.
- [x] 6.2 Run `./gradlew build` and commit (`docs: ...`).

## 7. Integration check

- [x] 7.1 Run `./gradlew staticAnalysis` and `./gradlew :tooling:test`. Verify that no finding comes from a utility rule or `NoKotlinResult`, that the Konsist checks pass, and that `./gradlew build` still runs no detekt task.

## Workflow follow-up

- On archive, update the Purpose of `openspec/specs/static-analysis/spec.md`. It still says the capability "sets no rule policy beyond detekt's defaults".
- Archive only when the user says so.
