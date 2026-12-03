# Artifact review (light): be-utility-lint-rules

**Verdict:** Ready
**Reviewed:** 2026-12-03, schema `careful-planning`, repo kind `code`

| Pass | Blocker | Major | Minor |
|---|---|---|---|
| Testability | 0 | 1 | 1 |
| Security | 0 | 0 | 0 |
| Hidden assumptions | 0 | 0 | 2 |
| Design contract | 0 | 1 | 0 |

## Findings

### D1: `kotlin.Result` in three test helpers is not planned for
**Severity:** major · **Status:** applied with edits
**Location:** design.md > 8. Fixing existing findings; tasks.md > 3.1; decisions.md > Facts
**Current text:** "Where the exception value is compared or collected (the concurrency helpers in `AuthServiceIntegrationTest`, `BoardIntegrationTest` and `LabelServiceIntegrationTest`), a `try`/`catch` of the specific exception type the test expects."
**Failure scenario:** `BoardIntegrationTest.race` (`List<Result<T>>`, line 122), `LabelServiceIntegrationTest.race` and `assertOneWinnerOneUsedName` (lines 110, 125) and `AuthServiceIntegrationTest.inParallel` (line 90) return `kotlin.Result`, and `BoardConcurrencyIntegrationTest` consumes it through `isSuccess`, `isFailure`, `getOrThrow` and `exceptionOrNull`. A `try`/`catch` alone can't replace a collected list of mixed outcomes, so task 3.1 passes its `runCatching` grep while task 5.2 fails on `NoKotlinResult`. The implementer then improvises, for example with a suppression or a test class named `Result` that the rule ignores.
**Fix:** In design.md decision 8, replace the quoted sentence with: "The concurrency helpers (`BoardIntegrationTest.race`, `LabelServiceIntegrationTest.race`, `AuthServiceIntegrationTest.inParallel`) collect outcomes in a test-only sealed type `Outcome<T>` with `Success(value)` and `Failure(exception)`, declared as a nested type of the class that owns the helper (Konsist allows no new test-only package). Each thread catches `Exception` and records `Failure`. `BoardConcurrencyIntegrationTest`, `LabelServiceIntegrationTest.assertOneWinnerOneUsedName` and the `AuthServiceIntegrationTest` callers switch from `isSuccess`/`isFailure`/`getOrThrow`/`exceptionOrNull` to `Outcome`. No type named `Result` is introduced." Add to decisions.md Facts: "`kotlin.Result` is used as `List<Result<T>>` in `BoardIntegrationTest`, `LabelServiceIntegrationTest` and `AuthServiceIntegrationTest`, consumed by `BoardConcurrencyIntegrationTest`." Extend task 3.1's verification: "... and `grep -rnE 'runCatching|Result<' */src/test` finding nothing." Add `BoardConcurrencyIntegrationTest` to the test sources listed under Impact in proposal.md.

### T1: "the command fails" can't fail, and "clean" is not observable
**Severity:** major · **Status:** applied
**Location:** specs/static-analysis/spec.md > Utility rules name the project utility to use > Message names the replacement; Clean code base
**Current text:** "**THEN** a finding is reported for that call, its message names the injected `Clock`, and the command fails" / "**THEN** none of the utility rules reports a finding"
**Failure scenario:** design.md's Non-Goals say `./gradlew detekt` may still fail on default-rule findings, so "the command fails" holds even when the rule is inactive in `:board`. "None of the utility rules" names no rule ids, so a check can't tell their findings apart from default-rule findings.
**Fix:** Message names the replacement → "**THEN** the `:board` detekt SARIF report contains a `ForbiddenMethodCall` finding at that line whose message contains `Clock`". Clean code base → "**THEN** the merged SARIF report `build/reports/detekt/merge.sarif` contains no finding from `ForbiddenMethodCall`, `ForbiddenImport`, `ForbiddenAnnotation` or `cardigan:NoKotlinResult`, or from any rule id that replaces them under design decision 1's fallback". Wrong implementation caught: the rules configured but not applied to `:board` (for example a bad `excludes` pattern), or an entry without a `reason`.

### T2: "report only when config/detekt/detekt.yml is used" has no testable meaning
**Severity:** minor · **Status:** applied
**Location:** specs/static-analysis/spec.md > Utility rules name the project utility to use
**Current text:** "The rules SHALL report only when `config/detekt/detekt.yml` is used"
**Failure scenario:** A test can't tell whether this sentence means "inactive in detekt's default config" or "never active for any other config file", so any check passes.
**Fix:** "The utility rules SHALL be inactive in detekt's default config, and the shared config `config/detekt/detekt.yml` SHALL activate them." Wrong implementation caught: `NoKotlinResult` active by default in its rule set provider.

### A1: The wall-clock list leaves easy routes to the system clock
**Severity:** minor · **Status:** applied
**Location:** specs/static-analysis/spec.md > Wall-clock reads outside the Clock are flagged; decisions.md > D3
**Current text:** "every `now()` call without a `Clock` argument on `Instant`, `LocalDate`, `LocalDateTime`, `LocalTime`, `OffsetDateTime` and `ZonedDateTime`, ... `Clock.systemUTC()`, `Clock.systemDefaultZone()` and `Clock.system(...)`"
**Failure scenario:** `Clock.tickMillis(ZoneOffset.UTC)` (also `tickSeconds`, `tickMinutes`) returns a system clock, and `OffsetTime.now()`, `Year.now()`, `YearMonth.now()` and `MonthDay.now()` read the wall clock. None of them is reported, although D3's intent is "no wall-clock read without the `Clock`". This needs the user's OK to extend D3. It doesn't contradict D3.
**Fix (if the user agrees, as an amendment to D3):** append to the requirement: "..., and every `Clock.tickMillis`, `Clock.tickSeconds` and `Clock.tickMinutes` call, and every `now()` call without a `Clock` argument on `OffsetTime`, `Year`, `YearMonth` and `MonthDay`." Add the matching signatures to design.md decision 3.

### A2: One suppression silences every entry of the shared rule instance
**Severity:** minor · **Status:** applied
**Location:** design.md > 1. Three scopes through rule instances; specs/static-analysis/spec.md > Agreed exceptions are suppressed at the narrowest declaration
**Current text:** "| `ForbiddenMethodCall` | all sources | console output, `runCatching`, wall-clock reads, legacy date types |"
**Failure scenario:** `@Suppress("ForbiddenMethodCall")` on `ApplicationConfig.clock()` or on `JwtTokenTest`'s `Date` properties also hides a `println` or `runCatching` added there later. The spec says a suppression silences "the rule", which reads as only the agreed finding.
**Fix:** Add under Risks / Trade-offs in design.md: "[A `@Suppress` names the whole rule instance, so it also hides other banned calls in the same declaration] → accepted; suppressions sit on the smallest declaration, which keeps the blind spot small."

## Trust boundaries

This change adds no runtime boundary (network, auth, user input, storage). The relevant boundary is code written by agents passing the check:
- Fully qualified use of `SecurityContextHolder`, `Normalizer` or Jackson 2 without an import: not caught. The spec states this and accepts it.
- Aliased imports or extension receivers for call-based bans: type resolution resolves the real function, so these are caught.
- A broad `@Suppress` (on a class or `@file:`) with no reason: the spec forbids it, but nothing enforces it. Review catches it. Not a finding, since adding enforcement is a new decision.
- System-clock routes outside the list: see A1.
- Tests passing with fakes while production differs: not applicable. The rules are static and run on real sources.

## Coverage

All 12 ADDED requirements and their 26 scenarios were checked, along with proposal.md, design.md, tasks.md, decisions.md, `openspec/config.yaml`, AGENTS.md (CLAUDE.md is a symlink to it), the main `static-analysis` spec, `config/detekt/detekt.yml` and `DetektConventionPlugin.kt`, plus a repo-wide grep for every banned API. All five artifacts are present, and there is no other active change. Not read: `:tooling` rule sources and tests, detekt's default config, and the detekt 2 rule-instance or `allowedImports` behavior (deferred to task 1.1 by design). Shared specs were not read, since the change touches none.

## Applied changes

- `design.md`: decision 8 uses a test-only `Outcome<T>` for the concurrency helpers (D1); decision 3 has the extra wall-clock signatures (A1); Risks notes the whole-instance suppression (A2).
- `specs/static-analysis/spec.md`: the SARIF-based THEN clauses for "Message names the replacement" and "Clean code base" (T1); the activation sentence (T2); the extended wall-clock list (A1).
- `tasks.md`: task 3.1 covers the `Result` helpers and greps for `runCatching|Result<` (D1).
- `proposal.md`: mentions the `Outcome` replacement and `BoardConcurrencyIntegrationTest` (D1), and `Clock.tick*()` (A1).
- D1 was applied with edits: the Facts line for decisions.md was not added, because decisions.md is not edited here.
- Contradictions with decisions.md: D3 lists the banned wall-clock calls and doesn't include `Clock.tick*` or `now()` on `OffsetTime`, `Year`, `YearMonth` and `MonthDay`. The spec now goes beyond that list, as the user approved. D3 and the Facts list of test findings (no `kotlin.Result` helpers) should be updated by whoever owns decisions.md.
- No non-standard artifacts in the change folder. `openspec validate be-utility-lint-rules --strict` passes.
- Accepted risks: none rejected.
