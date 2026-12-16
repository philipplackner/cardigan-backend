# Design

## Context

`:board` has boards, columns and labels. The parts `be-boards` prepared for cards exist and are reused unchanged: `BoardRepository.lockByIdAndOwner` (row lock with a bounded wait), `requireInRange`, `shiftForMove`, `FieldOutOfRangeException` and the cascade pattern with `@OnDelete`. `codePointOrder` and `Label.nameKey` give the label order.

Constraints that shape this design:

- `BoardService.get` returns `BoardWithColumns`, and `BoardDto.columns` uses `ColumnDto`, which the column endpoints return too.
- `LabelService.delete` deletes one row and knows neither cards nor boards. `JpaLabelRepository` takes row locks without a time limit.
- `@Required` can't be put on list entries, and `@ValidUuid` accepts `null`, so `{"labelIds": [null]}` would pass validation today.
- There is no migration yet. Dev has existing board rows, so a new `NOT NULL` column needs a database default.
- Test-first: the scaffold is committed while all existing tests still run unchanged, so it must not break an existing constructor call, fake or API assertion.

## Goals / Non-Goals

**Goals:**
- One lock rule for everything that touches cards, free of deadlocks.
- One query per entity type when loading a board, regardless of how many cards it has.
- A card model `be-import-export` can fill directly.

**Non-Goals:**
- A general ordering framework, pagination or caching.
- Events. Label and card live in the same module and change in one transaction.
- Optimistic locking (`@Version`). Shared `domain-ordering` asks for last write wins with no version check.

## Decisions

### Public surface

New unless marked otherwise. All in `com.plcoding.cardigan.board`.

**`domain/model`**

```kotlin
data class Card(
    val id: UUID, val boardId: UUID, val columnId: UUID, val number: Int,
    val title: String, val description: String, val labels: List<Label>,
    val position: Int, val createdAt: Instant, val updatedAt: Instant,
)   // init: number >= 1, position >= 0, no label ID twice, otherwise IllegalArgumentException

/** Null means the field was not sent. */
data class CardChanges(
    val title: String? = null, val description: String? = null, val labelIds: Set<UUID>? = null,
)

data class BoardSummary(val board: Board, val cardCount: Int)

fun List<Label>.sortedByName(): List<Label>          // Label.kt, by nameKey in code point order

// changed
data class Board(..., val updatedAt: Instant, val lastCardNumber: Int = 0)   // init: lastCardNumber >= 0
data class BoardWithColumns(val board: Board, val columns: List<Column>, val cards: List<Card>)
```

`Card.labels` has no guaranteed order. `Card.toCardDto()` is the one place that sorts them.

**`domain/exception`**: `CardNotFoundException(cardId: UUID)`, a `ResourceNotFoundException`.

**`domain/repository`**

```kotlin
interface CardRepository {
    fun findByIdAndBoardId(id: UUID, boardId: UUID): Card?
    fun findAllByBoardId(boardId: UUID): List<Card>      // all columns; by position within a column
    fun findAllByColumnId(columnId: UUID): List<Card>    // in position order
    fun countByColumnId(columnId: UUID): Int
    fun countByBoardIds(boardIds: Collection<UUID>): Map<UUID, Int>   // boards without cards are missing
    fun save(card: Card): Card                           // inserts or updates, including the label set
    fun delete(id: UUID)
    fun shiftPositions(columnId: UUID, first: Int, last: Int, delta: Int)   // keeps updatedAt
    fun closeGapAfter(columnId: UUID, position: Int)                        // keeps updatedAt
    fun findBoardIdsByLabelId(labelId: UUID): Set<UUID>
    fun detachLabel(labelId: UUID, now: Instant)         // removes it from every card, sets their updatedAt
}

// added to LabelRepository
fun findAllByIdsAndOwnerId(ids: Set<UUID>, ownerId: UUID): List<Label>
fun lockAllByIdsAndOwnerId(ids: Set<UUID>, ownerId: UUID): List<Label>   // shared lock until the transaction ends
```

Both label lookups leave out IDs that name no label of the owner, and return an empty list for an empty set.

**`service`**

```kotlin
class CardService(boardRepository, columnRepository, cardRepository, labelRepository, clock) {
    fun get(ownerId: UUID, boardId: UUID, cardId: UUID): Card
    fun requireLabels(ownerId: UUID, labelIds: Set<UUID>)
    fun create(ownerId: UUID, boardId: UUID, columnId: UUID, title: String): Card
    fun update(ownerId: UUID, boardId: UUID, cardId: UUID, changes: CardChanges): Card
    fun move(ownerId: UUID, boardId: UUID, cardId: UUID, columnId: UUID, position: BigInteger): List<Card>
    fun delete(ownerId: UUID, boardId: UUID, cardId: UUID)
}

// changed
class BoardService(boardRepository, columnRepository, clock, cardRepository) {
    fun listSummaries(ownerId: UUID): List<BoardSummary>   // replaces list()
    fun requireBoard(ownerId: UUID, boardId: UUID)
}
class LabelService(labelRepository, clock, boardRepository, cardRepository)
```

Errors: a missing or foreign board is `BoardNotFoundException`, a column `ColumnNotFoundException`, a card `CardNotFoundException`, a label `LabelNotFoundException`. A position outside the range is `FieldOutOfRangeException("position", 0, max)`. Titles and descriptions arrive normalized and validated.

**`api`**

```kotlin
data class CardDto(id: UUID, columnId: UUID, number: Int, title: String, description: String,
                   labels: List<LabelDto>, position: Int, createdAt: Instant, updatedAt: Instant)
data class CardListDto(val cards: List<CardDto>)
data class BoardColumnDto(id: UUID, name: String, position: Int, createdAt: Instant, updatedAt: Instant,
                          cards: List<CardDto>)
data class CreateCardRequest(@Required @ValidText(min = 1, max = 200) val title: String?)
class UpdateCardRequest : PatchRequest() {
    @ValidText(min = 1, max = 200) var title: String?
    @ValidText(max = 10_000, multiline = true) var description: String?
    var labelIds: List<@Required @ValidUuid String?>?
}
data class MoveCardRequest(@Required @ValidUuid val columnId: String?, @Required val position: BigInteger?)

// changed: BoardDto.columns is List<BoardColumnDto>; BoardSummaryDto has cardCount: Int after key

fun Card.toCardDto(): CardDto
fun List<Card>.toCardListDto(): CardListDto              // keeps the given order
fun BoardWithColumns.toBoardColumnDtos(): List<BoardColumnDto>   // columns and cards by position
fun BoardSummary.toBoardSummaryDto(): BoardSummaryDto
@JvmName("boardSummariesToBoardListDto")   // only while the List<Board> overload exists
fun List<BoardSummary>.toBoardListDto(): BoardListDto    // keeps the given order
// removed together with the BoardSummaryDto change: Board.toBoardSummaryDto(), List<Board>.toBoardListDto()
fun CreateCardRequest.toCardTitle(): String              // normalized
fun UpdateCardRequest.toCardChanges(): CardChanges       // normalized; duplicate IDs collapse
fun UpdateCardRequest.wellFormedLabelIds(): Set<UUID>    // skips null and malformed entries; usable before validation
fun MoveCardRequest.toColumnId(): UUID
fun MoveCardRequest.toPosition(): BigInteger
fun MoveCardRequest.wellFormedColumnId(): UUID?          // null when missing or malformed; usable before validation

class CardController(cardService, columnService, requestValidator)
```

`CardController` has no class-level path below `/api/v1/boards/{boardId}`, because create sits under a column and the rest under `cards`.

### Data model

Table `board_service.cards`:

| Column | Type | Notes |
|---|---|---|
| `id` | `uuid` | primary key, assigned in the service |
| `board_id` | `uuid` | not null, foreign key to `boards.id`, `ON DELETE CASCADE`, never updated |
| `column_id` | `uuid` | not null, foreign key to `columns.id`, `ON DELETE CASCADE` |
| `number` | `integer` | not null, check `number >= 1`, never updated |
| `title` | `varchar(200)` | not null |
| `description` | `varchar(10000)` | not null, empty string when there is none |
| `position` | `integer` | not null, check `position >= 0` |
| `created_at`, `updated_at` | `timestamptz` | not null |

Unique constraint `cards_board_number_unique` on (`board_id`, `number`). Index `cards_column_position_idx` on (`column_id`, `position`), not unique, for the reason in `be-boards` D18.

`board_id` repeats what the column already says. It is there for the unique number and for loading a board's cards without a join. A card never changes its board, so the two can only differ through a bug; the service checks that the target column is in the locked board.

Table `board_service.card_labels`: `card_id` and `label_id`, together the primary key, both foreign keys with `ON DELETE CASCADE`, plus the index `card_labels_label_idx` on `label_id`. It is mapped as its own entity `CardLabelEntity` with an `@IdClass` and two lazy `@ManyToOne` with `@OnDelete`, like `ColumnEntity.board`. *Alternative:* `@ManyToMany`. Rejected: `@OnDelete` covers only one side of its join table, and it makes loading a collection per card easy to do by accident.

`boards.last_card_number`: `integer`, not null, `@ColumnDefault("0")`, so `ddl-auto: update` can add it to existing dev rows.

### Numbering

`Board.lastCardNumber` is the highest number ever assigned. Create reads it from the locked board, uses the next one, and saves the board with the new value and `updatedAt` in the same statement. A rolled back create gives its number back, and deletes never touch the counter. All other board writes copy the locked board, so they keep it. *Alternative:* `MAX(number) + 1`. Rejected: it reuses the number of a deleted newest card. A database sequence per board would leave gaps after a rollback and needs DDL per board.

### Locks

Every card write locks the board row first, as column writes do. Two operations also lock labels, and labels always come before boards:

1. **Labels**, in ascending ID order. A card update with a non-empty `labelIds` takes a shared lock (`PESSIMISTIC_READ`, `FOR SHARE`) on them. A label update or delete takes the exclusive lock it already takes today through `findByIdAndOwnerIdForUpdate`.
2. **Boards**, in ascending ID order. A card or column write locks one. A label delete locks every affected board.

Because everyone follows this order, no cycle is possible. While a label delete holds its exclusive lock, no request can attach that label, so the set of affected boards it reads afterwards can only shrink. A board that is gone by the time it is locked is skipped.

*Alternative:* lock boards first, then the label. Rejected: a card on a board that isn't locked yet could get the label in between, and the delete would have to start over.

Every lock wait is bounded by `cardigan.board.lock-timeout`. `SET LOCAL lock_timeout` moves out of `JpaBoardRepository` into the extension function `EntityManager.limitLockWait(timeout: Duration)` in `infra/database/repository`, which `JpaBoardRepository` and `JpaLabelRepository` call before a locking query. This also bounds the wait of a label rename, which is unlimited today. The limit counts per lock, so a label delete over several busy boards can take longer than 5 seconds in total.

### Card operations

Each write method is one `@Transactional` method. It reads `clock.instant()` once, after its last lock was granted, and uses that value everywhere. "Touch the board" means saving the locked board with that `updatedAt`.

- **Create**: lock the board, find the column in it, `position = countByColumnId`, number from the board, save the card, save the board.
- **Update**: lock the labels when `labelIds` is not empty (a missing one is 404), lock the board, find the card, build the changed card. If title, description and the set of label IDs are all equal to the stored ones, return the stored card without a write. Otherwise save the card and touch the board.
- **Move**: lock the board, find the card and the target column in it.
  - Same column: `requireInRange("position", position, n)`. At the current position return the column's cards without a write. Otherwise apply `shiftForMove` and save the card with the new position and its old `updatedAt`.
  - Other column: `requireInRange("position", position, n + 1)` with the target's count. `closeGapAfter` in the source, shift the target's positions from `position` up by one, save the card with the new column, position and `updatedAt`.
  - Touch the board. Return the source column's cards, followed by the target column's if it is another one.
- **Delete**: lock the board, find the card, delete it, `closeGapAfter`, touch the board.
- **Get**: board and card in one `REPEATABLE_READ` read-only transaction, like `BoardService.get`.

The moved card is saved after the bulk updates, which clear the persistence context, so its change isn't lost.

### Board and label operations

- `BoardService.get` and `rename` also load the board's cards. `create` returns an empty list. `listSummaries` loads the boards and then the counts with one grouped query, both in one `REPEATABLE_READ` read-only transaction.
- `BoardService.requireBoard(ownerId, boardId)` only looks up the board and throws `BoardNotFoundException`. `ColumnController.createColumn` and `BoardController.updateBoard` call it before validation instead of `get`, so a reference check doesn't load cards.
- `LabelService.delete`: lock the label (404 when missing), find the affected boards, lock them in ID order, then call `findBoardIdsByLabelId` again, because a change that held a board lock may have removed the label there meanwhile (D15). `detachLabel(labelId, now)`, touch only the locked boards that the second read still names, delete the label.
- `LabelService.list` uses `sortedByName()`.
- Column delete needs no new code. The database removes the cards.

### Loading cards

`JpaCardRepository` loads the card rows with one query and their labels with a second one that joins `card_labels` and `labels` under the same condition (board, column or card), then puts them together in memory. A full board takes four queries: board, columns, cards, labels.

`save` writes the card row and then only the difference in `card_labels`. The bulk queries are `@Modifying(flushAutomatically = true, clearAutomatically = true)`, as for columns.

### Request flow

References are resolved first, then the body is validated, then the service does the work and resolves everything again under the locks:

- `createCard`: `columnService.get`, validate, `cardService.create`.
- `updateCard`: `cardService.get`, `cardService.requireLabels(wellFormedLabelIds())`, validate, `cardService.update`.
- `moveCard`: `cardService.get`, `columnService.get` for `wellFormedColumnId()` when it isn't null, validate, `cardService.move`.

A malformed ID in the body can't be looked up, so it is left to validation. If the same request also names a well-formed unknown ID, the 404 wins.

### Changes to `:common`

- `@Required` gets `AnnotationTarget.TYPE`, so it works on list entries.
- `CardiganOpenApiCustomizer` needs no change: springdoc marks only properties as nullable, never the items of an array. A78 checks this on the generated document.

### OpenAPI

Tag `Cards` and the five operationIds of D13. `@ApiErrors(400, VALIDATION_FAILED)` on create, update and move, `@ApiErrors(404, NOT_FOUND)` on all five. The summaries of `getBoard`, `deleteBoard` and `deleteColumn` mention cards.

### Scaffold without breaking existing tests

The scaffold commit has to pass the existing tests as they are, and the new tests have to compile against it. So:

- New parameters of `BoardService`, `LabelService` and `BoardWithColumns` come last. In the scaffold they have a default (`null` for repositories, `emptyList()` for cards). The group that implements them removes the default.
- The two new `LabelRepository` methods have `TODO()` default bodies in the scaffold, so the existing fake still compiles. The defaults are removed with the implementation.
- `BoardService.list` stays until the group that implements `listSummaries` removes it. Its test callers move to `listSummaries` in that group's tests.
- `BoardDto` and `BoardSummaryDto` change only in that same group, because existing tests pin their exact shape. Component tests must therefore not name `BoardColumnDto` through `BoardDto.columns`, nor `BoardSummaryDto.cardCount`, or construct either DTO. They test `toBoardColumnDtos()` and `listSummaries()` instead. The changed response shapes are covered by the E2E tests. Existing tests that construct these DTOs are rewritten to read fields that both shapes have.
- `JpaLabelRepository` gets `EntityManager` and `BoardProperties` only with its implementation. `JpaLabelRepositoryTest` then also has to import `BoardConfig` and set `cardigan.board.lock-timeout`, as `BoardPersistenceTest` does. Both are harmless before that, so the change belongs to the tests of that group.
- The scaffold contains `CardController`, so the snapshot is regenerated in that commit and again when the board DTOs change.

### Test infrastructure

A `FakeCardRepository` in `board/src/test/.../fake`. `FakeBoardRepository` and `FakeColumnRepository` remove cards on delete, like the database cascade, through an optional constructor parameter. `FakeLabelRepository` implements the two new lookups. `BoardIntegrationTest` gets the `CardService`, the `LabelService` and a `CardRepository` wrapper whose `save` can fail on purpose, in the style of `FailingColumnRepository`.

## Risks / Trade-offs

- [A full board with many long descriptions is a large response] → Accepted (D3). Search needs the descriptions, and clients load a board only when it is opened or refreshed.
- [A move returns full cards of two columns, and clients send queued moves one by one] → Accepted (D11).
- [Deleting a widely used label locks many boards at once, so card changes on them wait until it is done] → The work per board is one small update. Waits are bounded, and a delete that can't get a lock changes nothing.
- [A deleted label and a deleted card look the same to a client that saves a card] → Accepted (D14). The cards-connect changes have to reload labels and the card after such a 404.
- [`cards.board_id` could disagree with the column's board] → Only `CardService` writes cards, always with a column it found in the locked board.
- [Positions have no unique constraint] → Same trade-off as for columns. The lock keeps them dense, and concurrency tests check it.
- [No cap on cards (D13), full descriptions in every board and move response (D3, D11), and no rate limit on card endpoints] → One account can build a board whose responses are hundreds of megabytes. A few parallel loads can exhaust the heap of the single instance, and parallel moves on it can hold all pool connections, which affects every user. The lock timeout bounds each wait, but not the work itself, and a label delete can wait once per affected board. Accepted for v1 by D13. A cap on cards per board or a per-user request limit needs its own decision, and should get one before the first public deployment.
- [`labelIds` has no size limit (D13), and every broken entry gets its own field error] → A 256 KB body can hold tens of thousands of broken entries and produce a response of several megabytes. Accepted for v1, because the body size limit bounds it. `be-import-export` has to look at this again if it raises the body limit for its path.
- [`last_card_number` is a 32-bit integer] → After an import with the number 1,000,000,000 more than a billion cards can still be created in that board.

## Migration Plan

Nothing is deployed. Dev gets the two tables and the new column through `ddl-auto: update` at the next start. The baseline migration has to carry the foreign keys with their cascades, both check constraints, the unique constraint, the composite primary key of `card_labels`, the indexes `cards_column_position_idx` and `card_labels_label_idx`, and the default of `last_card_number`. `ddl-auto: validate` checks none of these except the tables and columns themselves, so compare the migrated schema with the data model above by hand.
