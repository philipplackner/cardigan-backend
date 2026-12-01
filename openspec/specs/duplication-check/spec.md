# duplication-check Specification

## Purpose
Gives developers and agents one on-demand command that finds duplicated code with the locally installed jscpd and tells them how to handle each finding.

## Requirements

### Requirement: One command runs the duplication check
`./gradlew duplicationCheck` SHALL run jscpd once over the whole project, from the project root, with the project root's `.jscpd.json` as its configuration. The command SHALL take no options that change the scanned paths or the configuration.

#### Scenario: Run from the root
- **WHEN** a developer runs `./gradlew duplicationCheck`
- **THEN** jscpd scans the project root using the settings in the root `.jscpd.json`

#### Scenario: Run twice without changes
- **WHEN** the command runs a second time without any file change
- **THEN** jscpd runs again; the result is never taken from a previous run or the build cache

### Requirement: The command needs jscpd installed
Before scanning, the command SHALL check that a `jscpd` executable is on the PATH and that `jscpd --version` exits with 0. Any version is accepted. jscpd SHALL NOT be downloaded or added as a project dependency.

#### Scenario: jscpd missing
- **WHEN** no `jscpd` executable is on the PATH
- **THEN** the command fails with a message that says it needs jscpd and to install it with `curl -fsSL https://jscpd.dev/install.sh | bash`

#### Scenario: jscpd not usable
- **WHEN** `jscpd` is on the PATH but `jscpd --version` exits with a non-zero code
- **THEN** the command fails with the same message

#### Scenario: jscpd installed
- **WHEN** `jscpd --version` exits with 0
- **THEN** the command goes on to scan

### Requirement: Clones fail the command by default
When jscpd reports at least one clone and `duplication.failOnFindings` is `true`, the command SHALL fail after printing jscpd's report and the guidance text. The project's `gradle.properties` SHALL set `duplication.failOnFindings=true`, and a missing property SHALL count as `true`.

#### Scenario: Clones found
- **WHEN** jscpd finds clones and the property is `true`
- **THEN** jscpd's report and the guidance text are printed and the command fails

#### Scenario: No clones
- **WHEN** jscpd finds no clones
- **THEN** the command succeeds and prints no guidance text

### Requirement: Clones can be reported as warnings
When `duplication.failOnFindings` is `false`, for example with `-Pduplication.failOnFindings=false`, the command SHALL print jscpd's report and the guidance text for clones and then succeed.

#### Scenario: Warning mode with clones
- **WHEN** a developer runs `./gradlew duplicationCheck -Pduplication.failOnFindings=false` and jscpd finds clones
- **THEN** jscpd's report and the guidance text are printed and the command succeeds

### Requirement: The switch accepts only true or false
`duplication.failOnFindings` SHALL accept `true` and `false`, ignoring letter case and surrounding whitespace. Any other value SHALL fail the command with a message that names the property and its allowed values.

#### Scenario: Invalid value
- **WHEN** a developer runs `./gradlew duplicationCheck -Pduplication.failOnFindings=maybe`
- **THEN** the command fails with a message naming `duplication.failOnFindings` and the values `true` and `false`

### Requirement: jscpd errors always fail
Any jscpd failure that is not a clone finding, such as a missing or invalid root `.jscpd.json` or a crash, SHALL fail the command, whatever `duplication.failOnFindings` is set to.

#### Scenario: Invalid config in warning mode
- **WHEN** the root `.jscpd.json` is not valid JSON and `duplication.failOnFindings` is `false`
- **THEN** the command fails and jscpd's error is shown

#### Scenario: Missing config
- **WHEN** the root `.jscpd.json` does not exist
- **THEN** the command fails

### Requirement: Guidance text on findings
When clones are found, the command SHALL print the guidance text below after jscpd's report, in both modes. It tells the reader to triage each clone as real or intentional duplication, how to record intentional clones, and where existing shared code lives.

#### Scenario: Text printed with findings
- **WHEN** jscpd finds clones
- **THEN** the output contains jscpd's list of clones followed by this guidance text, word for word:

"jscpd found duplicated code. Check each clone above and decide:
1. Real duplication: a code smell or architectural problem. A future change to this code would have to be made in every copy, and someone would have to remember all of them. Remove it: extract the shared code and use it from every place.
2. Intentional duplication: the copies only look alike and are expected to change independently. Only treat a clone as intentional once you and the user agree on it, or you are certain and say so in your summary. Then add the files of every copy to the "ignore" list in .jscpd.json so jscpd skips them from now on, and state why the duplication is intentional in your summary and in the commit message.
Before writing a new helper, look for existing utilities and shared files in the project that already cover this code, and use them instead. Shared code lives in :common, test helpers that several modules use live in :common testFixtures, and shared build code lives in build-logic. Code that a second module needs moves to :common instead of being copied."

### Requirement: Intentional clones are excluded through the config
A clone recorded as intentional SHALL be excluded by listing the files of every copy in the `"ignore"` list of the root `.jscpd.json`. The command SHALL NOT report clones between files on that list.

#### Scenario: Ignored files
- **WHEN** the files of both copies of a clone are in the `"ignore"` list
- **THEN** the command does not report that clone

### Requirement: Duplication check stays on demand
The duplication check SHALL NOT run as part of `build`, `check`, `staticAnalysis` or CI.

#### Scenario: Build and static analysis runs
- **WHEN** a developer runs `./gradlew build` or `./gradlew staticAnalysis`
- **THEN** jscpd does not run
