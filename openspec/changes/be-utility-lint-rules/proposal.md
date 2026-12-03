# Proposal

## Why

The backend has its own utility code for time, errors, validation, the request user and text, but nothing stops code from bypassing it with a stdlib or framework shortcut (`Instant.now()`, `ResponseStatusException`, `@NotBlank`, `SecurityContextHolder`, ...). Today only review catches that. Agents in particular reach for the shortcut. detekt with type resolution already runs on demand, so the conventions can be checked there.

## What Changes

- detekt reports these, with a message that names the project's utility to use instead:
  - `print`, `println`, `System.out`, `System.err` → an SLF4J logger
  - `runCatching` → let exceptions reach `CommonExceptionHandler`, or AssertK `assertFailure` / a specific `catch` in tests
  - `kotlin.Result` → throw the `:common` base exceptions
  - reading the wall-clock time without the `Clock` (`Instant.now()` and the other `now()` overloads without a `Clock`, `System.currentTimeMillis()`, `Clock.system*()`, `Clock.tick*()`) → the injected `Clock` bean, or a hard-coded instant in tests
  - `java.util.Date`, `java.util.Calendar` → `java.time`
  - built-in `jakarta.validation.constraints` annotations → `@Required`, `@ValidText`, `@ValidUuid`, `@ValidEnum`, `@ValidRange`
  - Jackson 2 imports (`com.fasterxml.jackson.*` except `com.fasterxml.jackson.annotation.*`) → Jackson 3 (`tools.jackson.*`)
  - in test sources: `Thread.sleep` → Awaitility
  - in main sources outside `:common`: `ResponseStatusException`, `ErrorResponseException`, `ProblemDetail.forStatus*` → the `:common` base exceptions and `problemDetail()`; `SecurityContextHolder` → `requestUserId`; `java.text.Normalizer` → `normalizeText` / `normalizePassword`
- The rules are configured as built-in detekt rules in `config/detekt/detekt.yml` where possible. A custom rule in the `cardigan` rule set covers `kotlin.Result`, which no built-in rule can see.
- Existing findings are fixed: 9 `runCatching` uses in tests, the `kotlin.Result` returned by the concurrency test helpers (replaced by a test-only `Outcome` type), a system clock in `JwtSecretStartupTest`, and 2 `Thread.sleep` uses in `BcryptPasswordHasherTest`, which move to Awaitility.
- Real exceptions get `@Suppress("<Rule>")` on the smallest declaration with a one-line reason: the production clock in `ApplicationConfig`, the system-time check in `ApplicationConfigTest`, the Nimbus `Date` API in `JwtTokenTest`, and the built-in constraint under test in `ValidatorsTest`.
- Awaitility is added as a test-only dependency.
- AGENTS.md lists the new rules next to the detekt commands.
- Nothing runs in `build`, CI or hooks. detekt stays on demand. Not breaking: no API, runtime or client-visible change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `static-analysis`: adds requirements for the rules that enforce the project's utility code, which source sets each rule checks, and how an agreed exception is suppressed.

## Impact

- Shared specs: none implemented or depended on. The rules enforce backend conventions only. No shared-spec requirement changes.
- Backend specs it relies on: `backend-time` ("One clock for all backend time", "Production time is the system time"). `error-responses` is the error model the error-response rule protects.
- Code: `config/detekt/detekt.yml`; `:tooling` (one new custom rule, its tests, `CardiganRuleSetProvider`); test sources in `:app`, `:common`, `:user` and `:board` (fixes and suppressions, including `BoardConcurrencyIntegrationTest`); `ApplicationConfig.kt` (suppression).
- Dependencies: `org.awaitility:awaitility` as a test dependency, with the version from the Spring Boot BOM.
- Docs: AGENTS.md.
- Other repos: mobile-utility and web-utility add comparable rules in their own repos. There is no technical dependency. Shared conventions: built-in rules where possible, and suppressions on the smallest declaration with a reason.
