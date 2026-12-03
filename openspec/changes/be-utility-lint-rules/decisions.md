# Decisions: be-utility-lint-rules

Confirmed with Philipp Lackner on 2026-12-03 (through the orchestrator session cardiganapp-04, together with mobile-utility and web-utility).

**Workflow**: Plain (careful-planning) — decided once for all three utility-rule changes. There is no blind test plan; the rules are checked by running detekt on the codebase. A custom rule still gets its unit tests in `:tooling`, as CLAUDE.md requires for every custom detekt rule.

## Summary

Adds detekt rules that make code use the backend's own utility code instead of stdlib or framework shortcuts: the injected `Clock`, the `:common` base exceptions and `problemDetail()`, `requestUserId`, `normalizeText`/`normalizePassword`, the `:common` Bean Validation constraints, an SLF4J logger, Jackson 3 and Awaitility. Built-in `Forbidden*` rules configured in `config/detekt/detekt.yml` do the work wherever they can; a custom `cardigan` rule covers only what they can't express. Test sources are checked too, except for the three rules that apply only to production code outside `:common`. Existing findings are fixed in this change; the few real exceptions get a narrow `@Suppress` with a one-line reason.

## Decisions

### D1 — Workflow
- **Question**: Test-first or plain?
- **Decision**: Plain. No `tests.md`. Rules are verified by running detekt; a custom rule gets unit tests in `:tooling`.
- **Alternatives**: Test-first.
- **Why**: Decided once for be-utility, web-utility and mobile-utility.
- **Depends on**: —

### D2 — Mobile-equivalent rules
- **Question**: Which mobile-equivalent rules does the backend get?
- **Decision**: No `print`/`println`/`System.out`/`System.err` (use an SLF4J logger). No `runCatching`, in main and test sources. No `kotlin.Result` (errors are thrown as the `:common` base exceptions).
- **Alternatives**: A rule against coroutines (`runBlocking`, `GlobalScope`, `kotlinx.coroutines`) — not chosen.
- **Why**: Exceptions must reach `CommonExceptionHandler`; the user dislikes `runCatching` in tests too.
- **Depends on**: —

### D3 — Time rules
- **Question**: Which time rules?
- **Decision**: No wall-clock read without the `Clock`: `Instant.now()`, `LocalDate.now()`, `LocalDateTime.now()`, `LocalTime.now()`, `OffsetDateTime.now()`, `ZonedDateTime.now()` (the overloads without a `Clock`), `System.currentTimeMillis()`, `Clock.systemUTC()`, `Clock.systemDefaultZone()`, `Clock.system(ZoneId)`. Main code uses the injected `Clock` bean, tests use a hard-coded `Instant` or `MutableClock`. `System.nanoTime()` stays allowed. Also no `java.util.Date`/`Calendar`; use `java.time`.
- **Alternatives**: Also forbid `System.nanoTime()`.
- **Why**: backend-time requires one replaceable clock; in tests `Instant.now()` gives a different value on every run. `nanoTime` measures elapsed time, which a `Clock` can't provide.
- **Depends on**: D7

### D4 — No UUID rule
- **Question**: Forbid `UUID.fromString` in favor of `parseCanonicalUuid`?
- **Decision**: No UUID rule at all.
- **Alternatives**: Forbid it.
- **Why**: The user sees no issue with `UUID.fromString` in tests.
- **Depends on**: —

### D5 — Thread.sleep
- **Question**: Forbid `Thread.sleep`, and how are the 2 existing uses handled?
- **Decision**: `Thread.sleep` is forbidden in test sources; the message points to Awaitility. Both uses in `BcryptPasswordHasherTest` move to Awaitility: the polling loop in `BlockingEncoder.awaitRunning` becomes `await().until { ... }`, the 200 ms hold becomes `await().during(...)` checking that 2 hashes keep running.
- **Alternatives**: Latch signalling plus a suppressed sleep; suppress both.
- **Why**: A sleep is usually wrong; Awaitility states the intent.
- **Depends on**: D11

### D6 — API and error-model rules
- **Question**: Which API rules?
- **Decision**: All four: (1) no built-in `jakarta.validation.constraints` annotations; use `@Required`, `@ValidText`, `@ValidUuid`, `@ValidEnum`, `@ValidRange`. (2) No hand-built error responses outside `:common`: no `ResponseStatusException`, `ErrorResponseException`, `ProblemDetail.forStatus`, `ProblemDetail.forStatusAndDetail`; throw the `:common` base exceptions, build bodies with `problemDetail()`. (3) No `SecurityContextHolder` outside `:common`; use `requestUserId`. (4) No `java.text.Normalizer` outside `:common`; use `normalizeText`/`normalizePassword`.
- **Alternatives**: Any subset.
- **Why**: Enforces CLAUDE.md conventions that only review catches today.
- **Depends on**: —

### D7 — Jackson 2
- **Question**: Forbid Jackson 2 imports?
- **Decision**: Yes: every `com.fasterxml.jackson.*` import except `com.fasterxml.jackson.annotation.*`, which Jackson 3 still uses.
- **Alternatives**: No rule.
- **Why**: CLAUDE.md: never mix in Jackson 2 artifacts.
- **Depends on**: —

### D8 — Rule kind
- **Question**: Built-in rules configured in detekt.yml, or custom rules?
- **Decision**: Built-in `ForbiddenMethodCall`, `ForbiddenImport` and `ForbiddenAnnotation` wherever they can express the rule, each entry with a reason that names the utility to use. A custom rule in the `cardigan` rule set only where no built-in can express it.
- **Alternatives**: All custom `cardigan:<Name>` rules.
- **Why**: Less code. Same choice as mobile-utility.
- **Depends on**: —

### D9 — Source sets
- **Question**: Do the rules check test sources?
- **Decision**: Yes, by default. The three "outside `:common`" rules from D6 (error responses, `SecurityContextHolder`, `Normalizer`) check main sources only, so tests outside `:common` keep setting the request user through `SecurityContextHolder`. `Thread.sleep` is checked in test sources only.
- **Alternatives**: Main only; main and test for every rule; a `:common` test fixture for the request user.
- **Why**: User: scan the test suite too, unless an anti-pattern is used on purpose and agreed on.
- **Depends on**: D6

### D10 — Existing findings and exceptions
- **Question**: What happens to code the new rules report, and how are real exceptions marked?
- **Decision**: Existing findings are fixed in this change: the 9 `runCatching` uses in tests become AssertK `assertFailure { }` or a `try`/`catch` of the specific exception; `JwtSecretStartupTest`'s `Clock.systemUTC()` becomes a fixed clock; `BcryptPasswordHasherTest` moves to Awaitility (D5). Real exceptions get `@Suppress("<Rule>")` on the smallest declaration plus one short comment saying why: `ApplicationConfig.clock()` (`Clock.systemUTC`, the production clock), `ApplicationConfigTest` "follows the system time" (`Instant.now()`, the backend-time scenario compares against real time), `JwtTokenTest` (`Date.from`, the Nimbus `JWTClaimsSet` API takes `Date`), `ValidatorsTest.LegacyRequest` (`@NotBlank`, tests how a built-in constraint is reported).
- **Alternatives**: Path excludes in detekt.yml; leave existing findings.
- **Why**: Suppress-at-site with a reason was decided once for be-utility and mobile-utility; fixing existing findings matches web-utility and mobile-utility.
- **Depends on**: D2, D3, D5, D6, D9

### D11 — Awaitility dependency
- **Question**: May the backend add Awaitility?
- **Decision**: Yes, test-only, through the version catalog. Approved by the user.
- **Alternatives**: No new dependency.
- **Why**: CLAUDE.md already names Awaitility in the test stack, but no module depends on it.
- **Depends on**: D5

### D12 — Specs and docs
- **Question**: Where are the rules recorded?
- **Decision**: The `static-analysis` spec gets the rule requirements. AGENTS.md (CLAUDE.md links to it) lists the rules next to the detekt commands.
- **Alternatives**: —
- **Why**: Existing pattern for static-analysis rules.
- **Depends on**: —

## Facts

- detekt 2.0.0-alpha.6 runs with type resolution on main, test and testFixtures sources; only on demand — source: `gradle/libs.versions.toml`, `openspec/specs/static-analysis/spec.md`
- `config/detekt/detekt.yml` holds only overrides; the `cardigan` rule set has only `NoMockingLibraries` — source: `config/detekt/detekt.yml`, `CardiganRuleSetProvider.kt`
- `ForbiddenMethodCall`, `ForbiddenImport` and `ForbiddenAnnotation` are off by default. Their default lists (`print`/`println`, `BigDecimal(Double)`/`BigDecimal(String)`, `measureTimeMillis`; Java annotations like `java.lang.SuppressWarnings`) therefore enforce nothing today. Setting our own `methods`/`annotations` list replaces the default list, so nothing that is enforced now is lost. Same outcome as mobile-utility — source: `default-detekt-config.yml` in `detekt-core-2.0.0-alpha.6.jar`
- detekt 2's API has a `RuleInstance` with an id separate from the rule name, so one rule may be configured more than once with different scopes — source: `dev.detekt.api.RuleInstance` in `detekt-api-2.0.0-alpha.6.jar`. The exact config syntax must be verified during implementation.
- `kotlin.Result` is imported by default, so an import rule can't see it — source: Kotlin default imports
- The backend has no Result type, no coroutines (`kotlinx.coroutines` is not a dependency) and no logger wrapper (SLF4J `LoggerFactory` is the logger) — source: `gradle/libs.versions.toml`, grep of `*/src`
- Main code has no findings for any chosen rule outside the utility implementations: `ApplicationConfig.kt` (`Clock.systemUTC`), `:common`'s `Text.kt` (`Normalizer`), `RequestUser.kt` (`SecurityContextHolder`), `ProblemDetails.kt`/`CommonExceptionHandler.kt` (`ProblemDetail`) — source: grep of `*/src/main`
- Test findings: 9 `runCatching` (`AuthServiceRegisterLoginTest`, `AuthServiceIntegrationTest`, `BoardIntegrationTest`, `LabelServiceIntegrationTest`), `Instant.now` in `ApplicationConfigTest`, `Clock.systemUTC` in `JwtSecretStartupTest`, `Date` in `JwtTokenTest`, 2 `Thread.sleep` in `BcryptPasswordHasherTest`, `@NotBlank` in `ValidatorsTest` — source: grep of `*/src/test`
- `:common` imports `com.fasterxml.jackson.annotation.*` 8 times in main; no other `com.fasterxml.jackson` import exists — source: grep
- Awaitility is in no build file; Spring Boot's BOM, which every Spring module applies as a platform, manages its version — source: `SpringModuleConventionPlugin.kt`, `gradle/libs.versions.toml`
- The `backend-time` scenario "Production clock precision" requires the clock to be within 1 second of the system time — source: `openspec/specs/backend-time/spec.md`
- Rule instances work in detekt 2.0.0-alpha.6: a config key `<Rule>/<instance>` (e.g. `ForbiddenMethodCall/tests`) adds an instance with its own list and its own `includes`/`excludes`; files are matched as `./<path relative to basePath>`. `@Suppress` takes the instance id (`ForbiddenMethodCall/tests`); `@Suppress("ForbiddenMethodCall")` silences only the instance with the plain id — source: scratch detekt run (task 1.1), `RuleDescriptor.kt` and `Suppressions.kt` in detekt-core
- `ForbiddenImport`'s `allowedImports: ['com.fasterxml.jackson.annotation.*']` exempts annotation imports from a `com.fasterxml.jackson.*` ban; `com.fasterxml.jackson.databind.ObjectMapper` is still reported — source: scratch detekt run (task 1.1)
- `ForbiddenMethodCall` with an explicit signature (`java.time.Instant.now()`, `java.time.LocalDate.now(java.time.ZoneId)`) leaves `now(clock)` unreported; `kotlin.runCatching` covers the receiver form; `java.io.PrintStream.println` catches `System.err.println` — source: scratch detekt run (task 1.1)

## Out of scope

- Rules for `UUID.fromString`, `UUID.randomUUID`, `LoggerFactory`, `String.length`
- Coroutine rules
- A `:common` test fixture for the request user
- Fixing detekt findings of default rules, and a baseline
- Running detekt in `build`, CI or hooks
- Product behavior; no shared-spec requirement is touched

## Deferred

- ~~Whether detekt 2 accepts one built-in rule configured twice with different scopes (rule instances)~~ — settled in task 1.1: yes (see Facts); no fallback rule needed
- ~~Whether `ForbiddenImport` can exempt `com.fasterxml.jackson.annotation.*` from a `com.fasterxml.jackson.*` ban~~ — settled in task 1.1: yes (see Facts); no package-by-package list needed
