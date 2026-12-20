# Slices: be-import-export

**Delivery**: Stack of 3 pull requests — export and import can be judged on their own, together they are too large for one sitting, and the import writes user data from untrusted files.
**Base branch**: dev

## S1 — feat(board): export a board as a JSON file

- **Branch**: `be-import-export/export-board`
- **Purpose**: Lets a user download one of their boards as a complete JSON file.
- **Why separate**: separate goal, too large to combine
- **Task groups**: "Board export"
- **Delivers**:
  - `board-import-export` > Export endpoint > all scenarios
  - `board-import-export` > Only the owner can export a board > all scenarios
  - `board-import-export` > Export reads one snapshot > Card created during the export
  - `board-import-export` > Time limit for the database work > Export over the limit
  - `board-import-export` > Import and export operations in the API document > Export operation
- **Tests**: C24, C25, C33, C44, C45. The acceptance tests of the export (A01-A07, A09, A51) are in S3 with all others.
- **Paths**: `board/src/main/.../board/{api,service,domain/model}`, the snapshot, the export time limit in `application.yaml`, the plan in `openspec/changes/be-import-export`
- **Ships**: user-visible
- **Reviewer focus**: Does the file contain exactly the shared format, and only data of the board's owner?
- **Risk**: low — a read-only endpoint on top of the existing board read
- **If it goes wrong**: users download incomplete or wrongly formatted files, and no stored data is affected
- **Undo**: revert the pull request
- **Estimated size**: ~200 changed lines, excluding generated files

## S2 — feat(board): read and check board export files

- **Branch**: `be-import-export/read-board-file`
- **Purpose**: Turns the bytes of an export file into a checked import model, or rejects it with the path and rule of the first problem.
- **Why separate**: foundation S3 builds on, with dense rules that deserve their own review
- **Builds on**: S1 — the file format that S1 writes and `domain/model/BoardFile.kt`
- **Task groups**: "Rejected files", "Board file reader"
- **Delivers**: none yet: foundation only
- **Tests**: C01, C07-C23, C47, C48, C50
- **Paths**: `board/src/main/.../board/{api/validation,api/dto,domain/model}`, `common/src/main/.../common/{domain/exception,api}`
- **Ships**: unreachable until S3, because no endpoint calls the reader
- **Reviewer focus**: Can a crafted file get past a rule, or cause a 500 instead of a 422?
- **Risk**: medium — many rules for untrusted input, all checked by unit tests
- **If it goes wrong**: once S3 is merged, broken data could be imported or valid files rejected
- **Undo**: revert the pull request
- **Estimated size**: ~350 changed lines, excluding generated files

## S3 — feat(board): import a board from a JSON file

- **Branch**: `be-import-export/import-board`
- **Purpose**: Lets a user upload an export file and get the board recreated in their account, all or nothing.
- **Why separate**: high risk
- **Builds on**: S2 — `BoardFileReader`, `BoardImport` and `InvalidExportFileException`; S1 — `BoardFileController`
- **Task groups**: "Acceptance tests", "Upload parsing", "Import storage and service", "Import endpoint", "Adversarial pass", "Integration"
- **Delivers**: every scenario of `board-import-export` that S1 doesn't list, and `error-responses` > Errors raised outside controllers use the same body > Oversized body with Content-Length
- **Tests**: C02-C06, C26-C32, C34-C43, C46, C49, C51, A01-A61
- **Paths**: `board/src/main/.../board/{api,service,domain/repository,infra/database/repository}`, `common/src/main/.../common/api`, `app/src/main/resources/application.yaml`, the snapshot, `AGENTS.md`
- **Ships**: user-visible
- **Reviewer focus**: Can an import touch another user's data, leave a part behind, or get a large body past the limits of any endpoint?
- **Risk**: high — writes user data from untrusted uploads, and changes body limits and write batching for the whole app
- **If it goes wrong**: users could get broken boards or wrong labels, and large uploads could exhaust the server for everyone
- **Undo**: revert the pull request. Boards that were already imported stay.
- **Estimated size**: ~500 changed lines, excluding generated files

## Shared files

| File | S1 adds | S2 adds | S3 adds |
|---|---|---|---|
| `board/.../domain/model/BoardFile.kt` | `BoardExport` | `BoardImport` and its parts | — |
| `board/.../api/controller/BoardFileController.kt` | `exportBoard` | — | `importBoard` |
| `board/.../api/mapper/BoardFileMappers.kt` | export mappers | — | `toImportBoardRequest` |
| `common/.../api/CommonExceptionHandler.kt` | — | `InvalidExportFileException` | `MultipartException` |
| `app/src/main/resources/application.yaml` | `export-timeout-seconds` | — | multipart, Tomcat, batch size, `import-timeout-seconds` |
| `app/src/test/resources/openapi/openapi.json` | `exportBoard` | — | `importBoard` |
| `AGENTS.md` | binary response exception, export in "Current state" | new base exception | multipart rule, import in "Current state" |
