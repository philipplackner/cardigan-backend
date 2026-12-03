# static-analysis Specification

## Purpose
Lets developers check the backend code with detekt and its architecture rules with Konsist from the terminal, on demand. It defines the tooling, its commands, one sample rule of each kind, and the utility rules that point code to the project's own utilities instead of shortcuts around them.

## Requirements

### Requirement: Modules opt in to detekt with one plugin
A Gradle module SHALL be analyzed by detekt when it applies the `cardigan.detekt` plugin and needs no other configuration. `:app`, `:common`, `:user`, `:board` and `:tooling` SHALL apply it. build-logic SHALL also be analyzed, with the same detekt version and config file.

#### Scenario: Opted-in modules
- **WHEN** `./gradlew detekt` runs
- **THEN** detekt analyzes `:app`, `:common`, `:user`, `:board`, `:tooling` and build-logic

#### Scenario: A new module opts in
- **WHEN** a new module applies only `cardigan.detekt` in its build file
- **THEN** the next `./gradlew detekt` analyzes that module

### Requirement: detekt analyzes main and test sources with type resolution
detekt SHALL analyze the main and test source sets of every analyzed module, with type resolution. Rules that need type resolution SHALL report findings.

#### Scenario: Finding in test code
- **WHEN** a test source file breaks a default detekt rule and `./gradlew detekt` runs
- **THEN** the finding is reported

#### Scenario: Type-resolution rule
- **WHEN** main code contains a safe call on a non-null receiver (`val s = "x"; s?.length`), which only the type-resolution rule `UnnecessarySafeCall` detects, and `./gradlew detekt` runs
- **THEN** an `UnnecessarySafeCall` finding is reported

### Requirement: detekt uses its default rules with one shared config
All analyzed code SHALL use detekt's default rule set and one config file at `config/detekt/detekt.yml`. The config SHALL hold only overrides of the defaults. Rules that duplicate ktlint's formatting checks SHALL be off, and no ktlint wrapper SHALL run inside detekt. There SHALL be no baseline file.

#### Scenario: Formatting is left to ktlint
- **WHEN** a file has a line longer than detekt's default limit and `./gradlew detekt` runs
- **THEN** detekt reports no finding for the line length

#### Scenario: No baseline
- **WHEN** existing code has findings and `./gradlew detekt` runs
- **THEN** every finding is reported; none is hidden by a baseline

### Requirement: detekt fails on any error
A requested detekt run SHALL fail when it reports at least one finding with severity error and SHALL succeed when it reports none. Findings with severity warning SHALL be reported but SHALL NOT fail the run. Every rule SHALL have severity error except `cardigan:LongComment`, which SHALL have severity warning.

#### Scenario: One error
- **WHEN** an analyzed module has one finding with severity error and `./gradlew detekt` runs
- **THEN** the command fails and names the finding

#### Scenario: Only warnings
- **WHEN** the only findings of the analyzed code are `cardigan:LongComment` warnings and `./gradlew detekt` runs
- **THEN** the command succeeds and the warnings are in the reports

#### Scenario: Clean code
- **WHEN** no analyzed code has a finding and `./gradlew detekt` runs
- **THEN** the command succeeds

### Requirement: KDoc on private functions and properties is flagged
detekt SHALL report, as errors and in all sources, a KDoc on a private function or a private property, through the built-in `DocumentationOverPrivateFunction` and `DocumentationOverPrivateProperty`. A `//` comment above them SHALL NOT be reported by these rules.

#### Scenario: KDoc on a private function
- **WHEN** a private function in main or test sources has a KDoc and `./gradlew detekt` runs
- **THEN** `DocumentationOverPrivateFunction` reports it and the run fails

### Requirement: Outdated KDoc tags are flagged
detekt SHALL report, as an error and in all sources, a KDoc whose `@param` and `@property` tags don't match the declaration's parameters, type parameters and constructor properties in names, order and completeness, through the built-in `OutdatedDocumentation` with its default settings. A KDoc without these tags SHALL NOT be checked.

#### Scenario: Renamed parameter
- **WHEN** a parameter is renamed and its `@param` tag keeps the old name, and `./gradlew detekt` runs
- **THEN** `OutdatedDocumentation` reports the KDoc and the run fails

### Requirement: Long comments are flagged as warnings
`cardigan:LongComment` SHALL report, as a warning and in all sources, a `//` or `/* */` comment with 3 or more non-empty lines or 150 or more characters of text. `//` comments on directly consecutive lines, each on its own line, SHALL count as one comment; a trailing comment after code SHALL count alone. The text SHALL be the comment's lines without the comment syntax and surrounding whitespace, joined by one space. KDoc SHALL NOT be checked. A comment whose text starts with `why:` or `Break vectors:` (case-sensitive) SHALL NOT be reported. The limits and prefixes SHALL be the rule's config (`maxLines: 2`, `maxLength: 149`, `exemptPrefixes`) in `config/detekt/detekt.yml`.

#### Scenario: Three comment lines
- **WHEN** a function contains three consecutive `//` lines and `./gradlew detekt` runs
- **THEN** `cardigan:LongComment` reports one warning at the first line and the run succeeds

#### Scenario: Why marker
- **WHEN** the same comment starts with `why:`
- **THEN** it is not reported

### Requirement: detekt can run for one module
`./gradlew :<module>:detekt` SHALL analyze only that module. There SHALL be no property that selects modules.

#### Scenario: One module
- **WHEN** `./gradlew :user:detekt` runs
- **THEN** only `:user` is analyzed and only its findings decide the result

### Requirement: detekt writes HTML and SARIF reports
Every analyzed module SHALL get an HTML and a SARIF report under its own `build/reports/detekt/`. A run of `./gradlew detekt` SHALL also write one merged SARIF report under the root `build/reports/detekt/`. When the run fails, every module's report and the merged report SHALL still be written for the modules that were analyzed.

#### Scenario: Reports after a run
- **WHEN** `./gradlew detekt` finishes
- **THEN** each analyzed module has an HTML and a SARIF report, and the root has a merged SARIF report with the findings of all modules

#### Scenario: Reports after a failed run
- **WHEN** `./gradlew detekt` fails on a finding in `:user`
- **THEN** `:user` has an HTML and a SARIF report and the root merged SARIF report contains that finding

### Requirement: Mocking libraries are flagged in test code
The custom rule `NoMockingLibraries` in the rule set `cardigan` SHALL report every import from `org.mockito` or `io.mockk` and their subpackages, including star and aliased imports, in test source sets. Matching is case-sensitive. It SHALL NOT check main source sets or fully qualified references without an import.

#### Scenario: Mockito import in a test
- **WHEN** a test file contains `import org.mockito.Mockito` and detekt runs
- **THEN** `cardigan:NoMockingLibraries` reports that import

#### Scenario: Star and aliased MockK imports
- **WHEN** a test file contains `import io.mockk.*` and `import io.mockk.mockk as m`
- **THEN** each import is reported once

#### Scenario: Different letter case
- **WHEN** a test file contains `import Org.Mockito.Mockito`
- **THEN** no finding is reported

#### Scenario: Similar package names
- **WHEN** a test file imports from a package that only starts with the same letters, such as `org.mockitox.Foo` or `io.mockkx.Bar`
- **THEN** no finding is reported

#### Scenario: Main source set
- **WHEN** a main source file imports `io.mockk.mockk`
- **THEN** `cardigan:NoMockingLibraries` reports nothing

#### Scenario: Qualified reference without import
- **WHEN** a test file calls `io.mockk.mockk<Foo>()` without importing it
- **THEN** `cardigan:NoMockingLibraries` reports nothing

#### Scenario: Suppressed
- **WHEN** a test file annotates the import's file with `@file:Suppress("cardigan:NoMockingLibraries")`
- **THEN** no finding is reported

### Requirement: Mocking-library findings have a fixed message
Each `NoMockingLibraries` finding SHALL have exactly the message `Import of '<path>' is not allowed. Use fakes instead of mocking libraries.`, where `<path>` is the imported path as written in the import, without an alias.

#### Scenario: Plain import
- **WHEN** a test file contains `import org.mockito.Mockito`
- **THEN** the finding's message is `Import of 'org.mockito.Mockito' is not allowed. Use fakes instead of mocking libraries.`

#### Scenario: Star import
- **WHEN** a test file contains `import io.mockk.*`
- **THEN** the finding's message is `Import of 'io.mockk.*' is not allowed. Use fakes instead of mocking libraries.`

### Requirement: The mocking rule is off unless configured
`NoMockingLibraries` SHALL run only when a detekt config activates it. The shared config SHALL activate it.

#### Scenario: Not configured
- **WHEN** detekt runs on a test file that imports `io.mockk.mockk` with a config that has no `cardigan` section
- **THEN** `cardigan:NoMockingLibraries` reports nothing

#### Scenario: Shared config
- **WHEN** detekt runs with `config/detekt/detekt.yml` on a test file that imports `io.mockk.mockk`
- **THEN** the import is reported

### Requirement: One command runs all static analysis
`./gradlew staticAnalysis` SHALL run detekt for every analyzed module and the Konsist checks. Both SHALL run even when the other fails. The command SHALL fail when detekt found an error or a Konsist check failed, and succeed otherwise. It SHALL list every detekt warning with its path, line, message and rule, and SHALL NOT fail on warnings.

#### Scenario: detekt fails
- **WHEN** detekt has a finding with severity error, the Konsist checks are clean, and `./gradlew staticAnalysis` runs
- **THEN** the Konsist checks still run and the command fails

#### Scenario: Only warnings
- **WHEN** detekt's only findings are warnings and the Konsist checks are clean
- **THEN** `./gradlew staticAnalysis` lists each warning and succeeds

#### Scenario: Both clean
- **WHEN** neither tool finds anything
- **THEN** `./gradlew staticAnalysis` succeeds

### Requirement: Custom rule tests run on demand
`./gradlew :tooling:test` SHALL run the unit tests of the custom detekt rules and SHALL NOT run the Konsist checks.

#### Scenario: Rule tests
- **WHEN** `./gradlew :tooling:test` runs
- **THEN** the `NoMockingLibraries` tests run and no Konsist check runs

### Requirement: Static analysis runs only on demand
detekt, the Konsist checks and the `:tooling` tests SHALL run only when one of their tasks is requested. `./gradlew build`, `./gradlew check` and `./gradlew test` SHALL NOT run them, and CI SHALL NOT run them.

#### Scenario: Build without static analysis
- **WHEN** `./gradlew build` runs while the code has detekt findings and a domain file imports Spring
- **THEN** no detekt task, Konsist check or `:tooling` test runs, and the build result does not depend on them

#### Scenario: CI unchanged
- **WHEN** CI runs for a push or pull request
- **THEN** it runs no detekt task, Konsist check or `:tooling` test

### Requirement: The tooling module stays out of coverage and mutation reports
`:tooling` SHALL NOT take part in `coverageReport` or `mutationReport`.

#### Scenario: Reports without tooling
- **WHEN** `./gradlew mutationReport` or `./gradlew coverageReport` runs
- **THEN** the report has no entry for `:tooling` classes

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
