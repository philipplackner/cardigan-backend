# Tasks

All packages are below `com.plcoding.cardigan`. "The design" is `design.md`, above all its sections "Public surface" and "Scaffold without breaking existing tests". Existing test code listed in "Changes to existing test code" of `tests.md` is changed in the `[red]` or `[acceptance-red]` task that names it here.

## 1. Acceptance tests [S3]

- [ ] 1.1 [acceptance-red] Write A01-A61 from tests.md in `app/src/test/kotlin/com/plcoding/cardigan/`, in the classes tests.md suggests: `BoardExportE2eTest`, `BoardImportE2eTest`, `BoardImportSizeE2eTest`, `BoardImportLoggingE2eTest`, `BoardImportConcurrencyE2eTest` and `BoardFileOpenApiSnapshotTest`. Add the multipart helper to `E2eTest` and make `CardApiE2eTest.awaitWaiting` `protected`.

## 2. Board export [S1]

- [ ] 2.1 [plain] Commit the change folder `openspec/changes/be-import-export` as the first commit of the branch. Verify with `openspec validate be-import-export --strict`.
- [ ] 2.2 [scaffold] Add `BoardExport` in `domain/model/BoardFile.kt`, the `BoardFile...Dto` classes, `toBoardFileDto()` and `toFileName()` in `api/mapper/BoardFileMappers.kt`, and `BoardExportService`, with stub bodies. Add `BoardFileController` with `exportBoard` (stub body, tag `Boards`, `@ApiErrors`, the 200 response documented as a binary string). Regenerate the snapshot with `./gradlew :app:updateOpenApiSnapshot`. Verify with `./gradlew build` passing and a snapshot diff that only adds `exportBoard` and no schema.
- [ ] 2.3 [red] Write C24, C25, C33, C44 and C45 from tests.md in `:board`, in `api/mapper` and `service`. Give `BoardIntegrationTest` the `BoardExportService`.
- [ ] 2.4 [green] Implement `BoardExportService.export` with its own read-only `REPEATABLE_READ` transaction and the time limit from `cardigan.board.export-timeout-seconds`, and set that value in `application.yaml`. Implement the two mappers. Verify with the tests of 2.3 passing.
- [ ] 2.5 [green] Implement `BoardFileController.exportBoard` with the `Content-Disposition` header. Verify with `./gradlew build` passing. The acceptance tests in 7.4 check its behavior.
- [ ] 2.6 [plain] Update `AGENTS.md`: the binary export response as the exception to the named DTO rule, and the export endpoint in "Current state". Verify that the text matches the code.

## 3. Rejected files [S2]

- [ ] 3.1 [scaffold] Add `InvalidExportFileException` to `BaseExceptions.kt` in `:common`, and its handler in `CommonExceptionHandler` with a stub body. Verify with `./gradlew build` passing.
- [ ] 3.2 [red] Write C01 from tests.md in `:common` `api`. Let `LogCapture` also expose the events of all levels.
- [ ] 3.3 [green] Map the exception to 422 `INVALID_EXPORT_FILE` and log path and rule in one INFO entry. Verify with the test of 3.2 passing.
- [ ] 3.4 [plain] Add the new base exception to `AGENTS.md`, in the `:common` tree and in "Where does X go?". Verify that both places name it.

## 4. Board file reader [S2]

- [ ] 4.1 [scaffold] Add `BoardImport`, `ImportedLabel`, `ImportedColumn` and `ImportedCard` to `BoardFile.kt`, and `BoardFileReader` in `api/validation` with a stub body. Move the text length limits of the request DTOs into constants next to the domain models and use them in the DTOs. Verify with `./gradlew build` passing and `openapi.json` unchanged.
- [ ] 4.2 [red] Write C07-C23, C47, C48 and C50 from tests.md in `:board` `api/validation` as `BoardFileReader...Test` classes.
- [ ] 4.3 [green] Implement the parsing step: the strict `JsonMapper`, the internal DTO classes in `api/dto/ImportedBoardFileDtos.kt`, the cap on entries past the item limits, and the mapping of every parser exception to a path and one of the rules `NOT_JSON`, `WRONG_TYPE` and `REQUIRED`. Verify with C09, C10, C11, C22, C23 and C47 passing as far as they don't need 4.4.
- [ ] 4.4 [green] Implement the checking step in the order of the design's "Reading the file", with the sort of combining marks in `domain/text`, also used by `normalizeBoardKey`. Verify with all tests of 4.2 and `./gradlew konsist` passing.

## 5. Upload parsing [S3]

- [ ] 5.1 [scaffold] Add `PathMultipartResolver` with a stub `isMultipart`, and `WebProperties.multipartPaths`. Don't register the resolver and don't change `application.yaml` yet. Verify with `./gradlew build` passing.
- [ ] 5.2 [red] Write C02-C04 and C49 from tests.md in `:common`, C05 in `:app`, and C06 in `RequestSizeLimitE2eTest` in place of the test that pins the missing resolver.
- [ ] 5.3 [green] Implement `PathMultipartResolver` and register it as `multipartResolver`. Let `RequestSizeLimitFilter` claim the container's input stream on every path that isn't in `cardigan.web.multipart-paths`. Map `MultipartException` to `MALFORMED_REQUEST` in `CommonExceptionHandler`, keeping 413 for size errors. Let `CardiganOpenApiCustomizer` treat classes documented in `@Operation(requestBody = ...)` as request DTOs. Verify with C02, C03, C04 and C49 passing.
- [ ] 5.4 [green] Set every remaining value of the design's "Configuration" table in `application.yaml`, and replace the comment about disabled multipart parsing with the reason for the path limit. Verify with C05, C06 and the rest of `RequestSizeLimitE2eTest` passing.

## 6. Import storage and service [S3]

- [ ] 6.1 [scaffold] Add `limitLockWaits()` to `BoardRepository`, `insertAll` to `ColumnRepository` and `CardRepository`, and `lockAllByNameKeysAndOwnerId` and `insertAllUnlessNameUsed` to `LabelRepository`, each with a temporary `TODO()` default body. Add `BoardImportService` with a stub body. Verify with `./gradlew build` passing.
- [ ] 6.2 [red] Write C28-C32 and C34-C43, C46 and C51 from tests.md in `:board`, in `infra/database/repository` and `service`. Add the new methods to the four fakes, make `TickingClock` `internal`, and extend `BoardIntegrationTest` with the import service, the hooks of the failing adapters, the label adapter and the lock holder that tests.md lists.
- [ ] 6.3 [green] Implement the five repository methods in the JPA adapters: the shared lock in ID order, the native `unnest` insert in name key order, and batches that flush and clear every 1,000 cards. Remove the default bodies from the interfaces. Verify with C34-C37 passing.
- [ ] 6.4 [green] Implement `BoardImportService.importBoard` in the order of the design's "Storing an import", with the time limit from `cardigan.board.import-timeout-seconds`. Verify with all tests of 6.2 passing and no `TODO()` left in the repository interfaces.

## 7. Import endpoint [S3]

- [ ] 7.1 [scaffold] Add `ImportBoardRequest` and `toImportBoardRequest()` with a stub body, and `importBoard` in `BoardFileController` with a stub body, consuming only `multipart/form-data`, with its documented request body and `@ApiErrors`. Regenerate the snapshot. Verify with `./gradlew build` passing.
- [ ] 7.2 [red] Write C26 and C27 from tests.md in `:board`, in `api/mapper` and `api/validation`.
- [ ] 7.3 [green] Implement `toImportBoardRequest()` and `importBoard`: read the parts, validate them, read the file, store it, return 201 with the full board. Verify with the tests of 7.2 passing.
- [ ] 7.4 [acceptance-green] Regenerate the snapshot with `./gradlew :app:updateOpenApiSnapshot` and make the acceptance tests of 1.1 pass. Verify with `./gradlew :app:test` passing and a snapshot diff against `dev` that only adds operations and schemas and has no schema of the file's content.
- [ ] 7.5 [plain] Update `AGENTS.md`: the import endpoint in "Current state", and the rule that multipart is parsed only for the paths in `cardigan.web.multipart-paths`, which also need a size limit of their own. Verify that the text matches the code.

## 8. Adversarial pass [S3]

- [ ] 8.1 [adversary] Attack the finished change, above all the file reader, the size limits with and without `Content-Length`, label races, ownership and rollback. Run mutation testing for `board` and `common`.

## 9. Integration [S3]

- [ ] 9.1 [plain] Run `openspec validate be-import-export --strict`, `./gradlew build` and `./gradlew konsist`. Verify that all three pass.
- [ ] 9.2 [plain] On the dev database, import a file with 20,000 cards, 200 columns, 500 labels and 10,000 links, export the board again, and delete it and its labels afterwards. Verify that both requests finish within the 30-second limit and report the measured times to the user. Also start the app with `cardigan.board.export-timeout-seconds=1`, hold `LOCK TABLE board_service.cards IN ACCESS EXCLUSIVE MODE` in another session on dev for 10 seconds, and export a board. Verify that the export fails with 500 while the lock is still held. If it doesn't, add `SET LOCAL statement_timeout` to both transactions as the design's "Time limits" describes.

## Workflow follow-up

- The user adds the pending rules (D3, D4, D6, D7) to `cardigan-specs`.
- Archive only when the user says so.
