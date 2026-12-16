# Tasks

All packages are below `com.plcoding.cardigan`. "The design" is `design.md`, above all its sections "Public surface" and "Scaffold without breaking existing tests". Test files named in "Changes to existing tests" of `tests.md` are changed in the `[red]` or `[acceptance-red]` task that names them here.

## 1. Acceptance tests

- [ ] 1.1 [acceptance-red] Write A01-A105 from tests.md in `app/src/test/kotlin/com/plcoding/cardigan/`: `CardE2eTest` and, where it keeps files readable, further `Card<Topic>E2eTest` classes, plus the existing `BoardE2eTest`, `LabelE2eTest` and `OpenApiSnapshotTest`. Update the assertions in `BoardE2eTest`, `ColumnE2eTest` and `OpenApiSnapshotTest` that tests.md lists as changed.

## 2. Required list entries in `:common`

- [ ] 2.1 [scaffold] Add `AnnotationTarget.TYPE` to `@Required` in `common/api/validation/Constraints.kt` and mention list entries in its KDoc. Verify with `./gradlew testClasses`.
- [ ] 2.2 [red] Write C15 from tests.md in `:common`, next to `FieldErrorsTest`. It may already pass, because the annotation target is its whole implementation.
- [ ] 2.3 [green] Activate the tests of 2.2. No further production code is expected. Verify with the tests of 2.2 passing.

## 3. Card model, requests and mappers

- [ ] 3.1 [scaffold] Add `Card`, `CardChanges`, `BoardSummary`, `List<Label>.sortedByName()`, `Board.lastCardNumber` (default 0, stays) and `BoardWithColumns.cards` (last, with the temporary default `emptyList()`). Add `CardDto`, `CardListDto`, `BoardColumnDto`, the three card requests and the card mappers, with stub bodies for the mappers and no `init` checks yet. Don't change `BoardDto` or `BoardSummaryDto`. Verify with `./gradlew build` passing and `openapi.json` unchanged.
- [ ] 3.2 [red] Write C01-C14 from tests.md in `:board` `domain/model`, `api/mapper` and `api/validation` as new test files.
- [ ] 3.3 [green] Implement the `init` checks of `Card` and `Board`, `sortedByName()` and the card mappers. Use `sortedByName()` in `LabelService.list`. Verify with the tests of 3.2 and the existing `LabelServiceTest` passing.

## 4. Persistence

- [ ] 4.1 [scaffold] Add the `CardRepository` interface, `CardEntity`, `CardLabelEntity` and `BoardEntity.lastCardNumber` with `@ColumnDefault("0")` as the design's data model describes, `JpaCardRepository` with stub bodies, and the two new `LabelRepository` methods with temporary `TODO()` default bodies. Verify with `./gradlew build` passing.
- [ ] 4.2 [red] Write C30-C44 from tests.md in `:board` `infra/database/repository` as `JpaCardRepositoryTest` and, for C43 and C44, new test files. Add the two lookups to `FakeLabelRepository`. Import `BoardConfig` and set `cardigan.board.lock-timeout` in `JpaLabelRepositoryTest`.
- [ ] 4.3 [green] Map `lastCardNumber` in the board entity mappers. Implement `JpaCardRepository` with `SpringDataCardRepository`, `SpringDataCardLabelRepository` and `CardEntityMappers.kt`, loading labels with one extra query. Verify with C30-C43 passing.
- [ ] 4.4 [green] Move `SET LOCAL lock_timeout` into `EntityManager.limitLockWait(timeout)` and call it before every locking query in `JpaBoardRepository` and `JpaLabelRepository`. Implement the two label lookups, with the locking one ordered by ID and using a shared lock. Remove the default bodies from `LabelRepository`. Verify with the tests of 4.2, `BoardLockTimeoutIntegrationTest` and `LabelServiceIntegrationTest` passing.

## 5. Card operations

- [ ] 5.1 [scaffold] Add `CardNotFoundException`, `CardService` with stub bodies, and `CardController` with the five operations, their operationIds, the tag `Cards`, `@ApiErrors` and stub bodies. Regenerate the snapshot with `./gradlew :app:updateOpenApiSnapshot`. Verify with `./gradlew build` passing and a snapshot diff that only adds card operations and schemas.
- [ ] 5.2 [red] Write C17, C18, C20-C27, C45, C48, C49 and C51-C55 from tests.md in `:board` `service` as `CardServiceTest` and `Card...IntegrationTest` classes. This bundle also holds the shared test infrastructure: `FakeCardRepository`, the optional card cascade in `FakeBoardRepository` and `FakeColumnRepository`, the hook in `FakeBoardRepository` that C58 needs, and in `BoardIntegrationTest` the `CardService`, the `LabelService` and the repository wrappers of C48-C50.
- [ ] 5.3 [green] Implement `CardService` as the design's sections "Numbering", "Locks" and "Card operations" describe. Verify with the tests of 5.2 passing.
- [ ] 5.4 [green] Implement `CardController` with the order of the design's "Request flow": references, validation, service. Verify with `./gradlew build` passing. The acceptance tests in 7.4 check its behavior.

## 6. Deleting a label

- [ ] 6.1 [scaffold] Add `boardRepository` and `cardRepository` as last parameters of `LabelService`, nullable with the temporary default `null`. Verify with `./gradlew build` passing.
- [ ] 6.2 [red] Write C19, C28, C46, C47, C50, C56 and C58 from tests.md in `:board` `service` as new test files. Pass the board and card fakes to `LabelService` in `LabelServiceTest` and `LabelControllerTest`.
- [ ] 6.3 [green] Implement `LabelService.delete` as the design's "Board and label operations" describes: label lock, affected boards in ID order, second read after the locks, detach, touch, delete. Make both new parameters required. Verify with the tests of 6.2 passing.

## 7. Cards in boards

- [ ] 7.1 [scaffold] Add `cardRepository` as the last parameter of `BoardService`, nullable with the temporary default `null`, and `listSummaries`, `BoardSummary.toBoardSummaryDto()` and `List<BoardSummary>.toBoardListDto()` (with a `@JvmName`) with stub bodies. Verify with `./gradlew build` passing.
- [ ] 7.2 [red] Write C29 and C57 from tests.md in `:board` `service`. Pass the card fake to `BoardService` in `BoardServiceTest`, `ColumnServiceTest`, `BoardControllerTest` and `ColumnControllerTest`, move the callers of `BoardService.list` to `listSummaries`, and rewrite the tests in `BoardDtoMappersTest` that construct `BoardDto` or `BoardSummaryDto` or call `Board.toBoardSummaryDto()` or `List<Board>.toBoardListDto()`, so that they compile before and after 7.3.
- [ ] 7.3 [green] Load cards in `BoardService.get` and `rename`, implement `listSummaries`, and remove `list`, `Board.toBoardSummaryDto()`, `List<Board>.toBoardListDto()` and the `@JvmName` of the new list mapper. Add `requireBoard` and use it for the reference checks in `ColumnController.createColumn` and `BoardController.updateBoard`. Use `BoardColumnDto` in `BoardDto`, add `cardCount` to `BoardSummaryDto`, and adapt the mappers and `BoardController`. Make the new `BoardService` parameter and `BoardWithColumns.cards` required. Mention cards in the summaries of `getBoard`, `deleteBoard` and `deleteColumn`. Verify with the tests of 7.2 passing and no temporary default or `TODO()` of this change left in `board/src/main`.
- [ ] 7.4 [acceptance-green] Regenerate the snapshot with `./gradlew :app:updateOpenApiSnapshot` and make the acceptance tests of 1.1 pass. Verify with `./gradlew :app:test` passing and a snapshot diff against `master` that removes or renames no path, field or enum value.
- [ ] 7.5 [plain] Update `AGENTS.md`: the "Current state" paragraph names the `cards` and `card_labels` tables and the card endpoints. Verify that the paragraph matches the code.

## 8. Adversarial pass

- [ ] 8.1 [adversary] Attack the finished change, above all numbering, dense positions across columns, the lock order between labels and boards, and ownership checks. Run mutation testing for `board` and `common`.

## 9. Integration

- [ ] 9.1 [plain] Run `openspec validate be-cards --strict`, `./gradlew build` and `./gradlew konsist`. Verify that all three pass.
- [ ] 9.2 [plain] Compare the entities with the design's data model: cascades, check constraints, the unique constraint, both indexes and the default of `last_card_number`. Verify with the table definitions of the Testcontainers database.

## Workflow follow-up

- Archive only when the user says so.
- The cards-connect changes of both clients sync the new `openapi.json`.
