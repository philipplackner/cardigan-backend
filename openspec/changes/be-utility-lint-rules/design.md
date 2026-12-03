# Design

## Context

See proposal.md (Why) and decisions.md. detekt 2.0.0-alpha.6 runs on demand with type resolution over main, test and testFixtures sources. `config/detekt/detekt.yml` holds only overrides and is shared with build-logic, which doesn't load the `cardigan` rule set (`config.excludes: ['cardigan.*']`). The built-in rules `ForbiddenMethodCall`, `ForbiddenImport` and `ForbiddenAnnotation` are off by default. Each rule has one `excludes`/`includes` scope, but the new bans need three scopes: all sources, test sources only, and main sources outside `:common`.

## Goals / Non-Goals

**Goals:**
- Every rule in the specs is active in the shared config, and `./gradlew detekt` reports none of their findings after the change.
- Each finding's reason names the replacement.

**Non-Goals:**
- Fixing findings of detekt's default rules. `./gradlew detekt` may still fail on those, as it does today.
- Catching fully qualified uses that the import-based bans can't see.

## Decisions

### 1. Three scopes through rule instances

Configure each built-in rule once per scope that needs it, using detekt 2's rule instances (one rule, several ids; the API has `RuleInstance` with an id separate from the rule name):

| Instance | Scope | Content |
|---|---|---|
| `ForbiddenMethodCall` | all sources | console output, `runCatching`, wall-clock reads, legacy date types |
| `ForbiddenMethodCall` (tests instance) | `includes: ['**/src/test/**', '**/src/testFixtures/**']` | `java.lang.Thread.sleep` |
| `ForbiddenMethodCall` (outside-common instance) | `excludes: ['**/common/src/**', '**/src/test/**', '**/src/testFixtures/**']` | `ResponseStatusException.<init>`, `ErrorResponseException.<init>`, `ProblemDetail.forStatus`, `ProblemDetail.forStatusAndDetail` |
| `ForbiddenImport` | all sources | Jackson 2 |
| `ForbiddenImport` (outside-common instance) | same excludes as above | `SecurityContextHolder`, `java.text.Normalizer` |
| `ForbiddenAnnotation` | all sources | the 22 `jakarta.validation.constraints` annotations |

The exact instance key syntax and the id that `@Suppress` takes for an instance are verified first, with a throwaway detekt run. **Fallback (decisions.md, Deferred):** if instances aren't supported, the two main-only "outside `:common`" bans become one custom rule `cardigan:CommonOnlyApis` with `excludes`, and `Thread.sleep` gets a custom `cardigan:NoThreadSleepInTests` with `includes`. That costs code and tests, but keeps D8 ("custom only where a built-in can't").

*Alternative:* path excludes per entry. Not possible: excludes apply to a whole rule.

### 2. Call-based where suppressions are needed, import-based elsewhere

A `@Suppress` on the smallest declaration (D10) only works when the finding sits inside that declaration. An import finding can only be suppressed for the whole file. So:
- `Date` (`JwtTokenTest`), the wall clock (`ApplicationConfig`, `ApplicationConfigTest`) and Bean Validation (`ValidatorsTest`) are detected at the call or annotation: `ForbiddenMethodCall` with signatures, `ForbiddenAnnotation`.
- Jackson 2, `SecurityContextHolder` and `Normalizer` have no agreed exception, so `ForbiddenImport` is enough. The spec states that a fully qualified use without an import is not caught, the same limitation `NoMockingLibraries` and Konsist accept.
- Error responses are detected at the constructor or factory call, because a type that is only imported (e.g. in a KDoc) is no problem.

### 3. Method signatures

`ForbiddenMethodCall` matches by fully qualified name, optionally with a parameter list. The wall-clock entries use explicit signatures so that `now(java.time.Clock)` stays allowed: `java.time.Instant.now()`, and for `LocalDate`, `LocalDateTime`, `LocalTime`, `OffsetDateTime`, `ZonedDateTime`, `OffsetTime`, `Year`, `YearMonth` and `MonthDay` both `now()` and `now(java.time.ZoneId)`. Further entries: `java.lang.System.currentTimeMillis`, `java.time.Clock.systemUTC`, `java.time.Clock.systemDefaultZone`, `java.time.Clock.system`, `java.time.Clock.tickMillis`, `java.time.Clock.tickSeconds`, `java.time.Clock.tickMinutes`, `java.util.Date.<init>`, `java.util.Date.from`, `java.util.Calendar.getInstance`, `java.util.GregorianCalendar.<init>`, `kotlin.io.print`, `kotlin.io.println`, `java.io.PrintStream.print`, `println`, `printf` and `format`, and `kotlin.runCatching` (covers both overloads). `System.out`/`System.err` are fields, so they are caught through the `PrintStream` methods. The backend writes to no other `PrintStream`.

### 4. Our lists replace detekt's default lists

Setting `methods` or `annotations` replaces the default list. The defaults (`print`/`println`, `BigDecimal(Double)`, `BigDecimal(String)`, `measureTimeMillis`; `java.lang.SuppressWarnings` and the other Java meta-annotations) are inactive today, so nothing that is enforced now is lost. `print`/`println` are in our list anyway. The others are not added (not decided; same outcome as mobile-utility).

### 5. Jackson 2 ban with the annotation exemption

`ForbiddenImport` with the pattern `com.fasterxml.jackson.*` plus `allowedImports` for `com.fasterxml.jackson.annotation.*`, if detekt 2's `allowedImports` works as an exemption. **Fallback (Deferred):** list `com.fasterxml.jackson.databind.*`, `core.*`, `module.*`, `datatype.*` and `dataformat.*` one by one.

### 6. `kotlin.Result` as a custom rule `cardigan:NoKotlinResult`

`kotlin.Result` is a default import, so `ForbiddenImport` never sees it, and `ForbiddenMethodCall` can't see a type in a signature. A custom rule in `:tooling` uses detekt 2's Analysis API (type resolution): it reports every type reference that resolves to `kotlin.Result` and every call to `kotlin.Result.Companion.success`/`failure`. A project class named `Result` resolves to a different class and isn't reported. Calls of `runCatching` are already reported by `ForbiddenMethodCall`; the `Result` they return is not reported a second time unless it is written as a type. The rule is off unless configured, like `NoMockingLibraries`. The shared config activates it for all sources. Unit tests in `tooling/src/test` cover the spec scenarios. *Alternative:* a syntactic check (a type named `Result` with no other `Result` imported). Rejected: it can't tell a same-package class named `Result` apart.

### 7. Reasons

Every entry carries a `reason` naming the replacement, e.g. `Use the injected Clock (main) or a hard-coded Instant (tests).`, `Throw a :common base exception and let CommonExceptionHandler answer.`, `Use Awaitility.`. detekt prints the reason in the finding message, which covers the spec's "names the replacement".

### 8. Fixing existing findings

- `runCatching` in tests: where the test checks one failure, `assertFailure { ... }` with AssertK assertions. The concurrency helpers (`BoardIntegrationTest.race`, `LabelServiceIntegrationTest.race`, `AuthServiceIntegrationTest.inParallel`) collect outcomes in a test-only sealed type `Outcome<T>` with `Success(value)` and `Failure(exception)`, declared as a nested type of the class that owns the helper (Konsist allows no new test-only package). Each thread catches `Exception` and records `Failure` (allowed in tests: `TooGenericExceptionCaught` excludes test sources by default). `BoardConcurrencyIntegrationTest`, `LabelServiceIntegrationTest.assertOneWinnerOneUsedName` and the `AuthServiceIntegrationTest` callers switch from `isSuccess`/`isFailure`/`getOrThrow`/`exceptionOrNull` to `Outcome`. No type named `Result` is introduced.
- `JwtSecretStartupTest`: `Clock.fixed(<hard-coded instant>, ZoneOffset.UTC)`.
- `BcryptPasswordHasherTest`: `awaitRunning` becomes `await().atMost(10, SECONDS).until { running.get() >= count }`. The 200 ms hold becomes `await().during(200, MILLISECONDS).atMost(1, SECONDS).until { encoder.running.get() == maxConcurrent }`. The assertions after it stay.
- Suppressions with a one-line why comment: `ApplicationConfig.clock()`, the `follows the system time` test function, `JwtTokenTest`'s `now`/`inFiveMinutes` properties (or the smallest enclosing declaration), and `ValidatorsTest.LegacyRequest`.

### 9. Awaitility

`awaitility = { module = "org.awaitility:awaitility" }` in `gradle/libs.versions.toml`, with no version (the Spring Boot BOM manages it, like `caffeine`), added as `testImplementation` in `:user` only, where it is used. Other modules add it when they need it.

### 10. Docs and spec purpose

AGENTS.md gets a short list of the utility rules and their replacements under Static analysis. The `static-analysis` spec's Purpose says it "sets no rule policy beyond detekt's defaults". That becomes wrong, so it is updated when the change is archived.

## Risks / Trade-offs

- [Rule instances or `allowedImports` behave differently in the alpha] → verify first; fallbacks are fixed in decisions 1 and 5.
- [Analysis-API rules need a test setup with a Kotlin environment] → detekt-test's Analysis API support; verify with the first test before writing the rule.
- [A `@Suppress` names the whole rule instance, so it also hides other banned calls in the same declaration] → accepted; suppressions sit on the smallest declaration, which keeps the blind spot small.
- [Import-based bans miss fully qualified uses] → accepted and stated in the spec.
- [The `PrintStream` ban also hits a deliberate stream] → none exists; a future one gets a suppression with a reason.
- [detekt 2.0 final changes config keys] → the change touches only config and one rule; a version bump revisits them.
