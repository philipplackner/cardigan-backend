# architecture-rules Specification

## Purpose
Defines the architecture rules the backend's Konsist checks enforce: domain dependencies, layer imports, DTO shape and naming, test packages and source-set presence. It also defines which modules and source sets the checks read.

## Requirements

### Requirement: The checks cover the application modules
The architecture checks SHALL read the main, test and testFixtures sources of `:app`, `:common`, `:user` and `:board`. They SHALL run through `./gradlew konsist` and `./gradlew staticAnalysis` only. A requested run SHALL fail when any check finds a violation, name every violating file or class, and succeed when none does. When a source file in one of those modules changes, the next requested run SHALL check it again rather than reuse an earlier result.

#### Scenario: Violation in :app
- **WHEN** a file in `:app` breaks one of the rules below and `./gradlew konsist` runs
- **THEN** the command fails and names that file

#### Scenario: Clean code
- **WHEN** no checked file breaks a rule and `./gradlew konsist` runs
- **THEN** the command succeeds

#### Scenario: Changed source after a clean run
- **WHEN** `./gradlew konsist` succeeded, then a file in `app/src` gains a violation, and `./gradlew konsist` runs again
- **THEN** the command fails and names that file

### Requirement: Domain packages import only an allowlist
A file in a `domain` package in the main or testFixtures sources SHALL import only from `kotlin`, `java`, the domain packages of its own module, and `com.plcoding.cardigan.common.domain`. Files in `:board` domain packages MAY also import from `com.ibm.icu`. Any other import SHALL be a violation.

#### Scenario: Spring import
- **WHEN** a file under `com.plcoding.cardigan.board.domain` imports `org.springframework.stereotype.Component`
- **THEN** the check fails and names that file

#### Scenario: Jackson import
- **WHEN** a file under `com.plcoding.cardigan.user.domain.model` imports from `tools.jackson`
- **THEN** the check fails and names that file

#### Scenario: Own module's infra
- **WHEN** a file under `com.plcoding.cardigan.user.domain` imports from `com.plcoding.cardigan.user.infra`
- **THEN** the check fails and names that file

#### Scenario: Another module's domain
- **WHEN** a file under `com.plcoding.cardigan.board.domain` imports from `com.plcoding.cardigan.user.domain`
- **THEN** the check fails and names that file

#### Scenario: ICU outside :board
- **WHEN** a file under `com.plcoding.cardigan.user.domain` imports `com.ibm.icu.lang.UCharacter`
- **THEN** the check fails and names that file

#### Scenario: Allowed imports
- **WHEN** a `:board` domain file imports from `kotlin`, `java.util`, `com.plcoding.cardigan.board.domain.model`, `com.plcoding.cardigan.common.domain.exception` and `com.ibm.icu.lang`
- **THEN** the check reports nothing for that file

### Requirement: The api layer never reaches persistence or HTTP clients
A file in an `api` package in main sources SHALL NOT import from any `infra` package of the project, `jakarta.persistence`, `org.springframework.data`, `org.springframework.jdbc`, `java.sql`, `org.springframework.web.client` or `org.springframework.web.service`. Test sources are not checked.

#### Scenario: Controller imports an entity
- **WHEN** a file under `com.plcoding.cardigan.board.api.controller` imports `com.plcoding.cardigan.board.infra.database.entity.BoardEntity`
- **THEN** the check fails and names that file

#### Scenario: api imports Spring Data
- **WHEN** a file under `com.plcoding.cardigan.user.api` imports from `org.springframework.data.jpa.repository`
- **THEN** the check fails and names that file

#### Scenario: api imports an HTTP client
- **WHEN** a file under `com.plcoding.cardigan.board.api` imports `org.springframework.web.client.RestClient`
- **THEN** the check fails and names that file

### Requirement: The service layer never reaches infra or api
A file in a `service` package in main sources SHALL NOT import from any `infra` or `api` package of the project. Test sources are not checked, because integration tests wire real adapters into the test context.

#### Scenario: Service imports an adapter
- **WHEN** a file under `com.plcoding.cardigan.user.service` imports from `com.plcoding.cardigan.user.infra.database.repository`
- **THEN** the check fails and names that file

#### Scenario: Integration test in a service package
- **WHEN** a `:board` test file under `com.plcoding.cardigan.board.service` imports `com.plcoding.cardigan.board.infra.database.repository.JpaLabelRepository`
- **THEN** the check reports nothing for that file

#### Scenario: Service imports a DTO
- **WHEN** a file under `com.plcoding.cardigan.board.service` imports `com.plcoding.cardigan.board.api.dto.BoardDto`
- **THEN** the check fails and names that file

### Requirement: DTO packages hold only DTO-shaped classes
Every top-level class in an `api.dto` package in main sources SHALL be a data class, an enum class, or a class whose direct superclass is `PatchRequest`. An interface, object or other class there SHALL be a violation.

#### Scenario: Plain class
- **WHEN** an `api.dto` package contains `class BoardFilter(val name: String?)`
- **THEN** the check fails and names that class

#### Scenario: Allowed shapes
- **WHEN** an `api.dto` package contains a data class, an enum class and a class extending `PatchRequest`
- **THEN** the check reports nothing

### Requirement: DTOs are named and placed consistently
Every top-level class in an `api.dto` package in main sources SHALL have a name ending in `Dto` or `Request`. Every non-private class in main sources whose name ends in `Dto` or `Request` SHALL be in an `api.dto` package; the abstract base `PatchRequest` is exempt.

#### Scenario: Wrong suffix in a DTO package
- **WHEN** an `api.dto` package contains `data class BoardResponse(...)`
- **THEN** the check fails and names that class

#### Scenario: DTO outside a DTO package
- **WHEN** `com.plcoding.cardigan.board.service` contains `data class BoardSummaryDto(...)`
- **THEN** the check fails and names that class

#### Scenario: Private helper
- **WHEN** a filter class declares a nested `private class LimitedRequest`
- **THEN** the check reports nothing for it

### Requirement: Test files sit in packages that exist in main
Every file in the test or testFixtures sources of a checked module SHALL have a package that also holds at least one file in the same module's main sources. Exempt are the module's root package (`com.plcoding.cardigan` for `:app`, `com.plcoding.cardigan.<module>` for the others), packages ending in `.fake` directly under the module's root package, and `com.plcoding.cardigan.testapi` in `:app`.

#### Scenario: Test in a made-up package
- **WHEN** a `:board` test file declares `package com.plcoding.cardigan.board.services`, which has no main file
- **THEN** the check fails and names that file

#### Scenario: Package only in another module
- **WHEN** a `:user` test file declares `package com.plcoding.cardigan.board.service`
- **THEN** the check fails and names that file

#### Scenario: Exempt packages
- **WHEN** test files are in `com.plcoding.cardigan.board`, `com.plcoding.cardigan.board.fake` and, in `:app`, `com.plcoding.cardigan.testapi`
- **THEN** the check reports nothing for them

### Requirement: Every module keeps a main and a test source folder
Every Gradle module of the build (`:app`, `:common`, `:user`, `:board`, `:tooling`) SHALL have the folders `src/main/kotlin` and `src/test/kotlin` on disk. A folder counts as present even when it holds no Kotlin file; a module without tests keeps the folder with a `.gitkeep`. build-logic is not checked.

#### Scenario: Missing test folder
- **WHEN** `board/src/test/kotlin` does not exist and `./gradlew konsist` runs
- **THEN** the command fails and names `:board` and `src/test/kotlin`

#### Scenario: Empty test folder
- **WHEN** `tooling/src/test/kotlin` holds only a `.gitkeep`
- **THEN** the folder check reports nothing for `:tooling`

### Requirement: Every checked source set contributes files
The checks SHALL fail when any of these module and source-set pairs has no Kotlin file in the checked sources: `main` and `test` of `:app`, `:common`, `:user` and `:board`, and `testFixtures` of `:common` and `:user`.

#### Scenario: testFixtures renamed
- **WHEN** `common/src/testFixtures` is renamed so that `:common` has no testFixtures Kotlin file and `./gradlew konsist` runs
- **THEN** the command fails and names `:common` and `testFixtures`

#### Scenario: All pairs present
- **WHEN** every listed pair has at least one Kotlin file
- **THEN** this check reports nothing
