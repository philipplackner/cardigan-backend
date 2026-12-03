# Spec Delta

## ADDED Requirements

### Requirement: Utility rules name the project utility to use
Every finding of a rule added for the project's utility code SHALL say what was found and name the project utility or library to use instead. The utility rules SHALL be inactive in detekt's default config, and the shared config `config/detekt/detekt.yml` SHALL activate them. They follow the existing on-demand, fail-on-any-finding behavior.

#### Scenario: Message names the replacement
- **WHEN** a main file in `:board` calls `Instant.now()` and `./gradlew detekt` runs
- **THEN** the `:board` detekt SARIF report contains a `ForbiddenMethodCall` finding at that line whose message contains `Clock`

#### Scenario: Clean code base
- **WHEN** this change is complete and `./gradlew detekt` runs
- **THEN** the merged SARIF report `build/reports/detekt/merge.sarif` contains no finding from `ForbiddenMethodCall`, `ForbiddenImport`, `ForbiddenAnnotation` or `cardigan:NoKotlinResult`, or from any rule id that replaces them under the fallback for rule instances

### Requirement: Console output is flagged
detekt SHALL report every call to Kotlin's `print` or `println` and every `print`, `println`, `printf` or `format` call on a `java.io.PrintStream` (which covers `System.out` and `System.err`), in main and test sources, pointing to an SLF4J logger.

#### Scenario: println in main
- **WHEN** a service calls `println("x")`
- **THEN** a finding is reported

#### Scenario: System.err in a test
- **WHEN** a test calls `System.err.println("x")`
- **THEN** a finding is reported

### Requirement: runCatching is flagged
detekt SHALL report every call to `runCatching`, with or without a receiver, in main and test sources. The message SHALL point to letting the exception propagate, AssertK `assertFailure`, or a `catch` of the specific exception.

#### Scenario: runCatching in a test
- **WHEN** a test contains `runCatching { service.login(credentials) }`
- **THEN** a finding is reported

#### Scenario: Receiver form
- **WHEN** main code contains `value.runCatching { parse() }`
- **THEN** a finding is reported

### Requirement: kotlin.Result is flagged
detekt SHALL report every use of the type `kotlin.Result` (as a declared type or type argument, or through `Result.success` or `Result.failure`) in main and test sources, pointing to the `:common` base exceptions. A project class that happens to be named `Result` SHALL NOT be reported.

#### Scenario: Result as a return type
- **WHEN** a function is declared `fun find(): Result<Board>` and `Result` is `kotlin.Result`
- **THEN** a finding is reported

#### Scenario: Result factory
- **WHEN** code calls `Result.failure(e)`
- **THEN** a finding is reported

#### Scenario: Own class named Result
- **WHEN** code declares and uses its own class `com.example.Result`
- **THEN** no finding is reported for it

### Requirement: Wall-clock reads outside the Clock are flagged
detekt SHALL report, in main and test sources, every `now()` call without a `Clock` argument on `Instant`, `LocalDate`, `LocalDateTime`, `LocalTime`, `OffsetDateTime`, `ZonedDateTime`, `OffsetTime`, `Year`, `YearMonth` and `MonthDay`, every `System.currentTimeMillis()` call, every `Clock.systemUTC()`, `Clock.systemDefaultZone()` and `Clock.system(...)` call, and every `Clock.tickMillis`, `Clock.tickSeconds` and `Clock.tickMinutes` call. `now(clock)` and `System.nanoTime()` SHALL NOT be reported.

#### Scenario: now without a Clock
- **WHEN** a test contains `val createdAt = Instant.now()`
- **THEN** a finding is reported that names a hard-coded instant or the injected `Clock`

#### Scenario: now with a Clock
- **WHEN** a service contains `Instant.now(clock)` or `clock.instant()`
- **THEN** no finding is reported

#### Scenario: Elapsed time
- **WHEN** a test measures a duration with `System.nanoTime()`
- **THEN** no finding is reported

#### Scenario: System clock
- **WHEN** a test configuration declares `Clock.systemUTC()`
- **THEN** a finding is reported

### Requirement: Legacy date types are flagged
detekt SHALL report creation of `java.util.Date`, `java.util.Calendar` and `java.util.GregorianCalendar` values, including `Date.from(...)` and `Calendar.getInstance(...)`, in main and test sources, pointing to `java.time`.

#### Scenario: Date from an instant
- **WHEN** a test contains `Date.from(clock.instant())`
- **THEN** a finding is reported

### Requirement: Built-in Bean Validation constraints are flagged
detekt SHALL report every annotation from `jakarta.validation.constraints` in main and test sources, pointing to `@Required`, `@ValidText`, `@ValidUuid`, `@ValidEnum` and `@ValidRange`. The project's own constraint annotations SHALL NOT be reported.

#### Scenario: NotBlank on a request field
- **WHEN** a request DTO property carries `@field:NotBlank`
- **THEN** a finding is reported

#### Scenario: Project constraint
- **WHEN** a request DTO property carries `@ValidText(max = 100)`
- **THEN** no finding is reported

### Requirement: Jackson 2 imports are flagged
detekt SHALL report every import from `com.fasterxml.jackson` and its subpackages in main and test sources, except imports from `com.fasterxml.jackson.annotation`, pointing to Jackson 3 (`tools.jackson`).

#### Scenario: Jackson 2 ObjectMapper
- **WHEN** a file contains `import com.fasterxml.jackson.databind.ObjectMapper`
- **THEN** a finding is reported

#### Scenario: Jackson annotation
- **WHEN** a file contains `import com.fasterxml.jackson.annotation.JsonInclude`
- **THEN** no finding is reported

### Requirement: Thread.sleep is flagged in tests
detekt SHALL report every `Thread.sleep` call in test and testFixtures sources, pointing to Awaitility. It SHALL NOT report `Thread.sleep` in main sources.

#### Scenario: Sleep in a test
- **WHEN** a test contains `Thread.sleep(200)`
- **THEN** a finding is reported

#### Scenario: Sleep in main
- **WHEN** a main file contains `Thread.sleep(200)`
- **THEN** this rule reports nothing

### Requirement: Hand-built error responses are flagged outside common
detekt SHALL report, in main sources of every module except `:common`, every creation of `ResponseStatusException` or `ErrorResponseException` and every `ProblemDetail.forStatus` or `ProblemDetail.forStatusAndDetail` call, pointing to the `:common` base exceptions and `problemDetail()`. Test sources and `:common` SHALL NOT be checked.

#### Scenario: ResponseStatusException in a controller
- **WHEN** a `:board` controller throws `ResponseStatusException(HttpStatus.NOT_FOUND)`
- **THEN** a finding is reported

#### Scenario: Error model itself
- **WHEN** `:common` main code calls `ProblemDetail.forStatus(...)`
- **THEN** no finding is reported

#### Scenario: Test outside common
- **WHEN** a `:user` test creates an `ErrorResponseException`
- **THEN** no finding is reported

### Requirement: Direct security context access is flagged outside common
detekt SHALL report, in main sources of every module except `:common`, every import of `SecurityContextHolder`, pointing to `requestUserId`. A fully qualified use without an import is not caught. Test sources and `:common` SHALL NOT be checked.

#### Scenario: Controller reads the security context
- **WHEN** a `:user` controller imports `org.springframework.security.core.context.SecurityContextHolder`
- **THEN** a finding is reported

#### Scenario: Controller test sets the request user
- **WHEN** a `:board` controller test sets an authentication through `SecurityContextHolder`
- **THEN** no finding is reported

### Requirement: Direct Unicode normalization is flagged outside common
detekt SHALL report, in main sources of every module except `:common`, every import of `java.text.Normalizer`, pointing to `normalizeText` and `normalizePassword`. A fully qualified use without an import is not caught. Test sources and `:common` SHALL NOT be checked.

#### Scenario: Mapper normalizes by hand
- **WHEN** a `:board` mapper imports `java.text.Normalizer`
- **THEN** a finding is reported

#### Scenario: Text helpers
- **WHEN** `:common`'s text helpers use `java.text.Normalizer`
- **THEN** no finding is reported

### Requirement: Agreed exceptions are suppressed at the narrowest declaration
A utility-rule finding that is agreed to be correct code SHALL be silenced only with `@Suppress` naming the rule, on the smallest declaration that contains it, with a one-line comment that says why. The shared config SHALL NOT exempt any file or path from a utility rule, apart from the scope each rule defines.

#### Scenario: Production clock
- **WHEN** the application's `Clock` bean is created with `Clock.systemUTC()` inside a method annotated `@Suppress` for that rule, with a reason comment
- **THEN** no finding is reported for it, and the same call in any other declaration is still reported

#### Scenario: Suppression scope
- **WHEN** a test class suppresses the wall-clock rule on one test function
- **THEN** an `Instant.now()` call in another function of that class is still reported
