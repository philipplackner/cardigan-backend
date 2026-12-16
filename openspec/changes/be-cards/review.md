# Artifact review: be-cards

**Verdict:** Ready
**Reviewed:** 2026-12-16, schema `careful-planning-tdd`, repo kind `code`

No blocker was found. All 13 findings are applied. The new wording itself has not been reviewed.

| Reviewer | Blocker | Major | Minor |
|---|---|---|---|
| Testability | 0 | 1 | 5 |
| Security | 0 | 1 | 2 |
| Hidden assumptions | 0 | 0 | 1 |
| Design contract | 0 | 1 | 3 |

These are the counts as reported. D4 is merged into A1, which leaves 13 findings: 3 major, 10 minor.

## Findings

### T1: A99 uses one clock time for both requests, so it can't detect a label delete that skips the card and board times
**Status:** applied

- Severity: major - this is the only test for the first outcome of "Delete while the label is attached", and the bug it names would pass it.
- Location: tests.md > A99 (order 1); specs/labels/spec.md > "A label delete and card changes at the same time" > "Delete while the label is attached"
- Current text: "a card without labels, a label; T1. Order 1: hold the board's row lock and line up the update first, then the delete." and "Either the update is 200 and the card's and the board's `updatedAt` are T1"
- Problem: The scenario requires "the delete's time as its and its board's `updatedAt`". The update and the delete both run at T1. The update itself sets the card and board to T1, so the expected value is already there before the delete does anything. The listed "Must fail when" (affected boards read before the label lock, "card loses the label without a new time") can't make the test fail.
- Failure scenario: `LabelService.delete` reads the affected boards before it has the label lock. It finds none, waits for the update, then deletes the label row, and the foreign key cascade removes the attachment. No time is moved. A99 still sees T1 and passes. C56, C58 and C47 don't cover this, because their label is already attached when the delete starts.
- Proposed fix (tests.md, A99): use the technique of A105 for order 1. Replace Arrange, Act and Expect with:
  > - Arrange: a card without labels, a label; T1. Order 1: hold the row lock of the card (`SELECT ... FOR UPDATE` on `board_service.cards`), so the update stops after it has the label and board locks and its time; line up the update first, then the delete. Order 2: hold the label's row lock and line up the delete first, then the update.
  > - Act: in order 1, move the clock to T2 (one more minute) while both wait; then release the lock
  > - Expect: the delete is 204 and no card carries the label. Order 1: the update is 200, and the card's and the board's `updatedAt` are T2, the time of the delete. Order 2: the update is 404 `NOT_FOUND` and the board is unchanged. Neither request is 500.

  In "Conventions > Held lock (E2E)", change "(or the same on `board_service.labels`)" to "(or the same on `board_service.labels` or `board_service.cards`)".
- Upstream: no
- Test sketch:
  - Level: integration (E2E)
  - Arrange and act: hold the card row, line up attach then label delete, advance the clock to T2, release.
  - Passes when: the update is 200, the delete is 204, the card has no label, and card and board have T2.
  - Fails when: the delete reads the affected boards before the label lock; the test sees T1 instead of T2.

### S1: The risk list doesn't say that one account can take down the instance for everyone
**Status:** applied

- Severity: major - any registered account can cause a full outage, but the missing caps are a settled decision, so only the record is wrong here.
- Location: design.md > Risks / Trade-offs
- Current text: "[No cap on cards] → A single account can create very large boards. A cap needs its own decision."
- Problem: the text names the large board but not its effect on other users. A description can take about 40 KB as UTF-8. `getBoard`, `updateBoard` and `moveCard` build complete card lists in memory, and even a move that changes nothing returns the whole column. Writes also do this while holding a pool connection and the board lock. `be-boards` and `be-labels` both recorded this kind of risk explicitly. Cards make it much worse, because a column name has 30 characters and a description has 10,000.
- Failure scenario: a script creates 5,000 cards with full descriptions on one board, which is about 200 MB per full-board response. A few parallel loads exhaust the heap. Alternatively, parallel moves on that board hold all pool connections, and logins of other users fail.
- Proposed fix: in `design.md`, replace the quoted line with: "[No cap on cards (D13), full descriptions in every board and move response (D3, D11), and no rate limit on card endpoints] → One account can build a board whose responses are hundreds of megabytes. A few parallel loads can exhaust the heap of the single instance, and parallel moves on it can hold all pool connections, which affects every user. The lock timeout bounds each wait, but not the work itself, and a label delete can wait once per affected board. Accepted for v1 by D13. A cap on cards per board or a per-user request limit needs its own decision, and should get one before the first public deployment." The alternative is to decide on a cap now, which means reopening D13.
- Upstream: no

### D1: The list mapper for `BoardSummary` is missing from the surface, so an existing test can't survive group 7
**Status:** applied with edits: task 7.3 also removes the temporary `@JvmName`.

- Severity: major - the implementer may not edit tests, and one uncompilable test file stops the whole `:board` test source set. It would surface during apply, as a blocked run.
- Location: design.md > Public surface (`api`) and "Scaffold without breaking existing tests"; tasks.md > 7.1-7.3; tests.md > Changes to existing tests
- Current text: "fun BoardSummary.toBoardSummaryDto(): BoardSummaryDto" (design), and "rewrite the tests in `BoardDtoMappersTest` that construct `BoardDto` or `BoardSummaryDto`, so that they compile before and after 7.3" (task 7.2)
- Problem:
  - Today's mappers are `Board.toBoardSummaryDto()` and `List<Board>.toBoardListDto()` in `BoardDtoMappers.kt`. Once `BoardSummaryDto` needs `cardCount`, neither can be built from a `Board`, so both have to go. No artifact says so.
  - `BoardDtoMappersTest` > "board list keeps the given order" calls both. It constructs `BoardListDto`, not `BoardDto` or `BoardSummaryDto`, so task 7.2's wording misses it.
  - It can't be rewritten to compile before and after 7.3 either, because the scaffold has no `List<BoardSummary>.toBoardListDto()`.
  - Adding that overload next to the existing one is a JVM signature clash unless one has `@JvmName`.
- Failure scenario: The test-writer leaves that test alone because the plan doesn't name it. In 7.3 the implementer adds `cardCount` and removes the `Board` mappers. `BoardDtoMappersTest` no longer compiles, so no `:board` test runs and the implementer has to stop.
- Proposed fix:
  - design.md, Public surface, after `BoardSummary.toBoardSummaryDto()`:
    ```kotlin
    @JvmName("boardSummariesToBoardListDto")   // only while the List<Board> overload exists
    fun List<BoardSummary>.toBoardListDto(): BoardListDto    // keeps the given order
    // removed together with the BoardSummaryDto change: Board.toBoardSummaryDto(), List<Board>.toBoardListDto()
    ```
  - tasks.md 7.1: replace "and `listSummaries` and `BoardSummary.toBoardSummaryDto()` with stub bodies" with "and `listSummaries`, `BoardSummary.toBoardSummaryDto()` and `List<BoardSummary>.toBoardListDto()` (with a `@JvmName`) with stub bodies".
  - tasks.md 7.2: replace "that construct `BoardDto` or `BoardSummaryDto`" with "that construct `BoardDto` or `BoardSummaryDto` or call `Board.toBoardSummaryDto()` or `List<Board>.toBoardListDto()`".
  - tasks.md 7.3: after "remove `list`" add ", `Board.toBoardSummaryDto()` and `List<Board>.toBoardListDto()`".
  - tests.md, `BoardDtoMappersTest` bullet: add "The list order test maps `BoardSummary` values through `List<BoardSummary>.toBoardListDto()`."
- Upstream: no

### T2: "The time of the request" is undefined for a request that waits
**Status:** applied with edits: in `specs/cards/spec.md` the rule and its scenario became a separate requirement, "A change that waited uses the time after its wait", because strict validation limits the length of a requirement.

**Note:** the hidden assumptions reviewer listed the same point as safe to leave implicit, because the design and C47 state it. The two differ only on whether the spec should say it too.

- Severity: minor - C47 pins the intended behavior, but its source is only the design, so the spec allows the opposite.
- Location: specs/cards/spec.md > "Card changes move updated times"; specs/labels/spec.md > "Deleting a label removes it from cards"
- Current text: "SHALL set the board's `updatedAt` to the time of the request" and "to one and the same time: the time of the request"
- Problem: For a request that waits for a lock, this can mean arrival or the moment the lock is granted. Both readings fit the spec and give different `updatedAt` values. The design chooses "after its last lock was granted".
- Failure scenario: Request 2 arrives at T1 and waits for request 1, which finishes at T2. A test written from the spec expects T1, and C47 expects T2. With T1, the board's `updatedAt` can also move backwards.
- Proposed fix:
  - specs/cards/spec.md, append to the requirement text of "Card changes move updated times": "When a request has to wait for another change to the same board or label, the time of the request SHALL be the time after that wait ended."
  - Same file and requirement, add:
    > #### Scenario: Change that waited
    > - **WHEN** a card create waits for the board's row lock, and the clock moves one minute forward before the lock is released
    > - **THEN** the card's `createdAt` and the board's `updatedAt` are the later time
  - specs/labels/spec.md, "Deleting a label removes it from cards": replace "the time of the request." with "the time of the request, read after the delete's last wait for a lock ended."
  - tests.md: add the new scenario to the coverage table with C47.
- Upstream: no
- Test sketch:
  - Level: integration
  - Arrange and act: hold the board lock, start a create, advance the clock once it waits, release.
  - Passes when: both times are the later time.
  - Fails when: `clock.instant()` is read before the lock; the test sees the earlier time.

### T3: "SHALL NOT block each other forever" can't be falsified
**Status:** applied

- Severity: minor - A100 and C56 test the real intent, but the requirement itself has no bound.
- Location: specs/labels/spec.md > "A label delete and card changes at the same time"
- Current text: "The requests SHALL NOT block each other forever."
- Problem: No test can observe "forever". Postgres also breaks every deadlock by itself, so the sentence is true even when the lock order is wrong. The visible effect of a wrong order is a 500, which the sentence doesn't forbid.
- Failure scenario: Boards are locked in query order. Two label deletes deadlock, Postgres aborts one, and it answers 500. Neither request blocked forever, so the sentence still holds.
- Proposed fix (specs/labels/spec.md), replace the sentence with: "Such requests SHALL NOT fail because of a deadlock: each SHALL finish with its normal response, or fail only because one lock wait reached the configured lock timeout."
- Upstream: no
- Test sketch:
  - Level: integration (A100 and C56 as planned)
  - Arrange and act: delete two labels that are on the same two boards, released from one barrier.
  - Passes when: both answer 204.
  - Fails when: boards are locked in no fixed order; one delete answers 500.

### T4: Three promises have no scenario, and one design promise isn't in any spec
**Status:** applied with edits: the label part was applied through A1.

**Note:** the label-wait requirement in this fix is merged into A1. Apply A1's wording for that part, and only the other three scenarios here.

- Severity: minor - tests.md already plans tests for all four, but two of the sources are only fragments of requirement text and one is only the design.
- Location: specs/boards/spec.md > "A full board embeds its cards"; specs/labels/spec.md > "Deleting a label removes it from cards"; specs/cards/spec.md > "Move validation"; design.md > Locks
- Current text: "SHALL be read as one consistent snapshot"; "SHALL change together or not at all"; "as the columns are when the move is applied"; design: "This also bounds the wait of a label rename, which is unlimited today."
- Problem: None of these has a WHEN/THEN. The last one changes behavior (a label rename can now fail with 500 after the timeout), and no spec states it.
- Failure scenario: After archiving, the main specs keep no observable example for these. Someone later removes `REPEATABLE_READ` or the label lock limit, finds no scenario that forbids it, and drops C57 or C46 as an implementation detail.
- Proposed fix:
  - specs/boards/spec.md, under "A full board embeds its cards":
    > #### Scenario: Card created while the board is read
    > - **WHEN** a card is created after a request has read the board row and before it reads the cards
    > - **THEN** the response shows the state before the create: the old `updatedAt` and no new card
  - specs/labels/spec.md, under "Deleting a label removes it from cards":
    > #### Scenario: Failure during a label delete
    > - **WHEN** a label is on cards of two boards and storing the second board's updated time fails
    > - **THEN** the delete fails, the label still exists, and both boards and their cards are as before
  - specs/cards/spec.md, under "Move validation":
    > #### Scenario: Target column shrinks while the move waits
    > - **WHEN** column Y has two cards, one of them is deleted, and a move of a card of X to position 2 in Y waits for that delete
    > - **THEN** the move is rejected with `position` `OUT_OF_RANGE` with `min` 0 and `max` 1, and X and Y have dense positions
  - specs/labels/spec.md, new requirement:
    > ### Requirement: Waits for a label are bounded
    > A label update, a label delete and a card update with `labelIds` SHALL NOT wait for a label's lock longer than the configured lock timeout. A request that reaches it SHALL fail with 500 `INTERNAL_ERROR` and SHALL change nothing.
    >
    > #### Scenario: Label stays locked
    > - **WHEN** a transaction holds a label's row lock longer than the configured lock timeout, and the label is renamed, deleted or attached to a card
    > - **THEN** the request fails once the timeout has passed, and the label, the card and the board are unchanged
  - tests.md: map these scenarios to C57, C50, C55 and C46 in the coverage table.
- Upstream: no
- Test sketch (label wait; the others are C57, C50 and C55 as planned):
  - Level: integration
  - Arrange and act: hold the label row with `FOR UPDATE` at a 300ms timeout, then rename the label.
  - Passes when: the rename fails with a lock exception within 5 seconds and the label is unchanged.
  - Fails when: `JpaLabelRepository` sets no `lock_timeout`; the call hangs past the test's limit.

### T5: C48-C51 compare through `BoardService.get`, which returns no cards until group 7
**Status:** applied

- Severity: minor - the tests become effective after task 7.3, but tasks 5.3 and 6.3 use them as proof before that.
- Location: tests.md > C49 (also C48, C50, C51); tasks.md > 5.3, 6.3, 7.3
- Current text: "`boardService.get` returns exactly the board as before"
- Problem: `BoardService.get` loads cards only from task 7.3 on. Until then `BoardWithColumns.cards` is the scaffold default `emptyList()`, so the comparison covers only the board and its columns.
- Failure scenario: In group 5 the position shifts run outside the move's transaction. The move fails, the shifted positions stay, and C49 is green. Task 5.3 is ticked off, and the bug shows up two groups later in a task that didn't cause it.
- Proposed fix:
  - tests.md, C49 Expect: "the move fails; `cardRepository.findAllByBoardId` returns exactly the cards as before, and `boardService.get` the same board and columns"
  - tests.md, "Conventions used below", add: "**Stored cards in module integration tests** are read with `cardRepository.findAllByBoardId`, not with `boardService.get`, which returns cards only from task 7.3 on. This applies to 'the board is unchanged' in C48, C50 and C51 too."
- Upstream: no
- Test sketch:
  - Level: integration
  - Arrange and act: make the next card save fail, then move A to the other column.
  - Passes when: all five cards read from the repository equal the ones before.
  - Fails when: `closeGapAfter` commits on its own; B and C come back at 0 and 1 instead of 1 and 2.

### T6: "No card change SHALL change the `updatedAt` ... of a column" is tested only for two of five changes
**Status:** applied

- Severity: minor - a likely slip, but limited to one timestamp.
- Location: specs/cards/spec.md > "Card changes move updated times"; tests.md > A49, A60, A61
- Current text: "No card change SHALL change the `updatedAt` of another card or of a column." and scenario "Move within the column": "the board's `updatedAt` is the time of the move, and no card's `updatedAt` changes"
- Problem: Only "Create" and "Move to another column" check columns. An update, a move within the column and a delete don't.
- Failure scenario: The delete or the in-column move also saves the column with the new time, because it changed the column's order. A49 and A61 check only the cards and the board, so they pass, and clients see columns as changed.
- Proposed fix:
  - specs/cards/spec.md, "Move within the column" (under "Card changes move updated times"), THEN: "the board's `updatedAt` is the time of the move, and no card's and no column's `updatedAt` changes"
  - specs/cards/spec.md, "Labels changed", THEN: "the card's and the board's `updatedAt` are the time of the request, and no column's `updatedAt` changes"
  - specs/cards/spec.md, "Middle card deleted", THEN: append ", and the column's own `updatedAt` is unchanged"
  - tests.md, A49, A60 and A61 Expect: append "; the `updatedAt` of X, Y and Z is T0"
- Upstream: no
- Test sketch:
  - Level: integration (E2E)
  - Arrange and act: one minute after setup, delete B from X, then load the board.
  - Passes when: the board has T1 and all three columns have T0.
  - Fails when: the delete also saves the column; X has T1.

### S2: `labelIds` is an unbounded list that reports one error per entry
**Status:** applied

- Severity: minor - it needs an account and many parallel requests, and the body limit bounds each request.
- Location: design.md > Risks / Trade-offs (missing entry); specs/cards/spec.md > Invalid entries in labelIds
- Current text: "a `null` entry SHALL produce `REQUIRED`, each with the entry's index in `field`"
- Problem: `labelIds` has no size limit, and every broken entry becomes its own violation and field error. With the 256 KB body limit, a list of empty strings holds roughly 87,000 entries. By my estimate the response is then 4 to 5 MB, with many times that in temporary validation objects.
- Failure scenario: an account sends many such PATCH requests in parallel to one existing card. Each small request costs a large amount of memory and CPU, and nothing limits the rate.
- Proposed fix: add to `design.md` > Risks / Trade-offs: "[`labelIds` has no size limit (D13), and every broken entry gets its own field error] → A 256 KB body can hold tens of thousands of broken entries and produce a response of several megabytes. Accepted for v1, because the body size limit bounds it. `be-import-export` has to look at this again if it raises the body limit for its path." The alternative is a maximum number of entries in `labelIds`, which is a product decision.
- Upstream: no

### S3: The migration plan leaves out the `card_labels` primary key and both indexes
**Status:** applied

- Severity: minor - nothing is deployed yet, but no startup check and no planned test would notice the missing indexes.
- Location: design.md > Migration Plan
- Current text: "The baseline migration has to carry the cascades, both check constraints, the unique constraint and the default of `last_card_number`."
- Problem: the list reads as complete, but the composite primary key of `card_labels` and the indexes `cards_column_position_idx` and `card_labels_label_idx` are missing. Hibernate's `validate` checks tables and columns, not keys or indexes. C40 catches a missing primary key once tests run on migrations. Nothing catches a missing index.
- Failure scenario: the baseline is written from this list. Production starts, and every label delete scans all attachments of all users while it holds locks. Every move and column delete scans the whole `cards` table. One user's normal actions get slower as other users add data, and S1 becomes easier to trigger.
- Proposed fix: in `design.md`, replace the quoted sentence with: "The baseline migration has to carry the foreign keys with their cascades, both check constraints, the unique constraint, the composite primary key of `card_labels`, the indexes `cards_column_position_idx` and `card_labels_label_idx`, and the default of `last_card_number`. `ddl-auto: validate` checks none of these except the tables and columns themselves, so compare the migrated schema with the data model above by hand."
- Upstream: no

### A1: Card updates and label renames can fail with 500 on a label lock, but no spec says so
**Status:** applied with edits: the last sentence and its scenario became a separate requirement, "Card updates can share a label", because strict validation limits the length of a requirement. The user confirmed the wider use of the 500 by asking to apply all recommendations.

**Merged:** also reported as D4 and as the label part of T4. All three propose the same requirement; this wording is the most complete. D4 adds that the 500 on a label rename changes a shipped endpoint, and names leaving that wait unlimited, as today, as the alternative. **Needs the user's confirmation:** D14 accepts the 500 only for the label delete.

- Severity: minor - the design covers the mechanism and C46 tests it, so the code will probably be right. The specs would still be archived without a client-visible failure.
- Location: specs/labels/spec.md > "A label delete waits for affected boards only for a limited time". Also affects specs/labels/spec.md > "Delete while the label is attached", and specs/cards/spec.md > "Lock wait ends at the timeout".
- Current text: "When a wait for one lock reaches the configured lock timeout, the delete SHALL fail with 500 `INTERNAL_ERROR` and SHALL change nothing."
- Problem:
  - The specs describe lock timeouts only for a label delete and for waits on a board's own row.
  - The design also makes a card update with a non-empty `labelIds` wait for label locks, and it newly limits the wait of a label rename or recolor: "This also bounds the wait of a label rename, which is unlimited today" (design.md > Locks).
  - A label delete keeps its exclusive label lock while it waits up to 5 seconds for each affected board. The design says the total can exceed 5 seconds. Any other request that needs that label can therefore hit its own timeout first.
  - D14 accepts the 500 only for the label delete. `proposal.md` doesn't mention the changed label rename.
  - The existing `board-columns` requirement "Board lock waits are bounded" says requests on different boards "SHALL NOT wait for each other's board lock". Through the label lock they now can, indirectly.
- Assumption: A label lock is never held long enough for another request to notice, so only board lock waits need specified timeout behavior.
- Failure scenario:
  - `Bug` is on cards of boards X and Y, and both boards are busy. A delete of `Bug` locks the label, waits 4 seconds for X and then 4 seconds for Y.
  - Meanwhile the user attaches `Bug` to a card on the idle board Z. That PATCH fails with 500 after 5 seconds, although nobody is writing to Z.
  - The spec says the result is "one of exactly two" (200 or 404). A client developer or tester reading the specs would treat the 500 as a bug. A later change could also remove the limit, because only the design asks for it.
- Proposed fix:
  1. In `specs/labels/spec.md`, add after the requirement "A label delete waits for affected boards only for a limited time":

```
### Requirement: Waits for a label are bounded
A card update with a non-empty `labelIds`, a label update and a label delete SHALL wait for a running change of the same label, but not longer than the configured lock timeout. A label delete keeps its label locked while it waits for the affected boards, so a card update that names this label can wait even when its own board is free. A request that reaches the lock timeout SHALL fail with 500 `INTERNAL_ERROR` and SHALL change nothing. Card updates that name the same label SHALL NOT wait for each other because of the label.

#### Scenario: Label stays locked
- **WHEN** a transaction holds the row lock of a label longer than the configured lock timeout, and a request renames the label, deletes it or attaches it to a card
- **THEN** the request fails once the timeout has passed, and the label, the card and the board are unchanged

#### Scenario: Label shared by two card updates
- **WHEN** a card update that names a label is still running and a card on another board is updated with the same label
- **THEN** the second update completes without waiting for the first
```

  2. In `specs/labels/spec.md`, scenario "Delete while the label is attached", replace "**WHEN** a label is deleted while a request attaches it to a card" with "**WHEN** a label is deleted while a request attaches it to a card, and no lock wait reaches the timeout".
  3. In `proposal.md` > What Changes, add: "- Card updates with labels, and label updates and deletes, wait for a running change of the same label at most as long as the lock timeout, and then fail with 500. Label renames had no limit before."
  4. In `tests.md` > Coverage, add: "| `labels` > Waits for a label are bounded > Label stays locked | C46 |" and "| `labels` > Waits for a label are bounded > Label shared by two card updates | C45 |".

  This extends the 500 that D14 accepted for the delete to two more requests, so the user should confirm it. Alternative: leave the specs alone and state this as an accepted trade-off in design.md > Risks.
- Upstream: no

### D2: The OpenAPI customizer change solves a problem the generator doesn't have
**Status:** applied

**Checked by the orchestrator:** `KotlinNullablePropertyCustomizer` in the springdoc 3.1.1 sources marks only properties and never looks at items. No document was generated.

- Severity: minor - harmless code, but it adds production logic to `:common` and a test for a state that doesn't occur.
- Location: design.md > Changes to `:common`; tasks.md > 2.2, 2.3; tests.md > C16; proposal.md > Impact
- Current text: "`CardiganOpenApiCustomizer` clears `nullable` on the items of a request array, because the Kotlin type of an entry is now `String?`."
- Problem: The stated reason doesn't match springdoc 3.1.1, the version in `libs.versions.toml`. `nullable` comes from its `KotlinNullablePropertyCustomizer`. That class loops over `kotlinClass.memberProperties`, checks `prop.returnType.isMarkedNullable`, and marks only the property's own schema. It never looks at type arguments or `items`. So `List<String?>?` gives a nullable array, which the customizer already clears, and items without `nullable`. I read the source and did not generate a document.
- Failure scenario: C16 goes red only because it builds an `ArraySchema` with nullable items by hand. The implementer adds a branch to make it pass, and that branch never runs on a real document.
- Proposed fix: Drop the customizer change and let A78 guard the real document, since it already asserts that no array item is nullable.
  - design.md: replace the bullet with "`CardiganOpenApiCustomizer` needs no change: springdoc marks only properties as nullable, never the items of an array. A78 checks this on the generated document."
  - tasks.md 2.2: "Write C15 from tests.md in `:common`, next to `FieldErrorsTest`. It may already pass, because the annotation target is its whole implementation."
  - tasks.md 2.3: "Activate the tests of 2.2. No further production code is expected. Verify with the tests of 2.2 passing."
  - tests.md: remove C16 and its entry in the Coverage row for "Request schemas".
  - proposal.md, Impact: change "(`@Required` on list entries, and the OpenAPI customizer for such lists)" to "(`@Required` on list entries)".
  - Alternative: keep the branch as a safeguard, and state that as the reason.
- Upstream: no

### D3: Creating a column or renaming a board loads every card just to check that the board exists
**Status:** applied

- Severity: minor - the result is correct, but the cost grows with a board size this change leaves unlimited.
- Location: design.md > Board and label operations
- Current text: "`BoardService.get` and `rename` also load the board's cards."
- Problem: `BoardService.get` is also used as a plain 404 check before validation. `ColumnController.createColumn` (line 50) and `BoardController.updateBoard` (line 67) call it and discard the result. After this change both calls also load all cards, descriptions and labels. `updateBoard` then loads them a second time in `rename`. The design doesn't mention these callers.
- Failure scenario: On a board with 500 cards and long descriptions, adding a column reads several megabytes from the database and throws them away. D8 kept cards out of column responses, but the read happens anyway.
- Proposed fix:
  - design.md, "Board and label operations", add: "`BoardService.requireBoard(ownerId, boardId)` only looks up the board and throws `BoardNotFoundException`. `ColumnController.createColumn` and `BoardController.updateBoard` call it before validation instead of `get`, so a reference check doesn't load cards."
  - design.md, Public surface, under `BoardService`: `fun requireBoard(ownerId: UUID, boardId: UUID)`
  - tasks.md 7.3, after "remove `list`": "Add `requireBoard` and use it for the reference checks in `ColumnController.createColumn` and `BoardController.updateBoard`."
- Upstream: no

## Security analysis

### Trust boundaries

#### Boundary: unauthenticated client to the card endpoints
- Attacker position: network access, no token.
- Attack path: call one of the five card routes without a token, hoping one is public or outside `/api/v1`.
- What they gain: access to or changes in card data.
- What stops it: all paths are under `/api/v1/boards/...`, where `SecurityConfig` requires authentication unless a `PublicRoutes` bean lists the route. The change adds no public route. A09 checks all five.

#### Boundary: user B to user A's board, column or card through the path
- Attacker position: registered user who knows or guesses IDs.
- Attack path: use A's board and card IDs, put A's card ID under B's own board, or put a card of one own board under another.
- What they gain: read, change or delete foreign cards, or learn that an ID exists.
- What stops it: "Cards are reachable only through their own board". `boardId` is resolved for the token subject first, then the column or card within that board, and all misses give the same 404. `CardRepository.findByIdAndBoardId` has no lookup by card ID alone. A68-A71 and C26 cover it.

#### Boundary: foreign IDs in the body (`labelIds`, `columnId`)
- Attacker position: registered user writing to their own card.
- Attack path: attach A's label to read its name and color, mix own and foreign labels, or move a card into a foreign column.
- What they gain: A's label content, or a card placed in A's board.
- What stops it: "Invalid entries in labelIds" and "Target column not found". Both label lookups filter by owner, and the update repeats the lookup under the lock. The owner filter is part of the locking query, so B can't hold locks on A's labels. Tests: A32, A48, C25, C44.

#### Boundary: request fields to server-controlled state
- Attacker position: registered user.
- Attack path: send `number`, `position`, `columnId` or `labelIds` where they aren't accepted, or huge positions that wrap to a valid `Int`.
- What they gain: forged numbers or broken positions.
- What stops it: "Other fields in the body are ignored", "Fields that can't be changed", and "Move validation" with `BigInteger`. Tests: A05, A24, A44, C22.

#### Boundary: deleting a label that spans several boards
- Attacker position: user B, or the owner racing their own requests.
- Attack path: delete A's label to detach it from A's cards, or attach a label while it is being deleted.
- What they gain: changes to A's cards, or attachments that point to nothing.
- What stops it: the owner-scoped label lock comes before any detach (A97). The exclusive label lock keeps new attachments out (A99). I also checked the implicit foreign key locks and found no cycle with the order labels, then boards.

#### Boundary: one account to the shared heap and connection pool
- Attacker position: any registered account. Registration is open and no email verification exists.
- Attack path: fill one board with many cards that have maximum-length descriptions, then load the board or move cards in parallel.
- What they gain: an outage for all users of the instance.
- What stops it: nothing. The size is uncapped by decision, but the design doesn't state this consequence. See S1 and S2.

#### Boundary: stored text to other clients
- Attacker position: registered user storing text in `title` or `description`.
- Attack path: store markup or control characters.
- What they gain: little. Only the owner ever reads the text.
- What stops it: shared `domain-card` "Card description" (plain text, never markup) and shared `text-length` "Invalid characters are rejected". C12 covers it.

### Test versus production

#### Invariant: Cards are reachable only through their own board
- What a test would do: two real users over HTTP against real Postgres (A68-A71), plus service tests with fakes (C26).
- What differs in production: nothing relevant. Boards never change owner, so there is no stale permission to exploit.
- How it fails: no realistic path found. The controller's pre-check could hide a missing check in the service, but C26 tests the service directly.
- What would close the gap: nothing needed.

#### Invariant: Only own labels can be attached
- What a test would do: A32 over HTTP, C25 with a fake, C44 against the real queries.
- What differs in production: the fake has its own owner filter, so C25 alone would prove little.
- How it fails: no realistic path, because C44 tests both real queries with a foreign ID in a mixed set.
- What would close the gap: nothing needed. The database does not enforce that a label and a card have the same owner, so `be-import-export` must do its own check when it writes cards.

#### Invariant: Card numbers are unique and never reused
- What a test would do: parallel creates (A64), a direct duplicate insert (C40), a failed create (C48).
- What differs in production: tests build the schema from entities, production builds it from a Flyway migration that doesn't exist yet.
- How it fails: a migration without the unique constraint would pass `validate`. The design names that constraint for the migration, and C40 catches a missing one once tests run on migrations.
- What would close the gap: already covered. S3 lists what the migration plan leaves out.

#### Invariant: Deleting a column or board removes its cards
- What a test would do: A53, A54 and C42 with native deletes.
- What differs in production: the same schema source difference.
- How it fails: a missing cascade makes deletes fail with 500. It does not leave readable cards behind. The design names the cascades.
- What would close the gap: already covered by the migration plan and C42.

#### Invariant: After a label delete no card carries the label
- What a test would do: A99 in both orders with held locks, then A100, A101, A105, C56 and C58, all but C58 on real Postgres.
- What differs in production: more parallel requests.
- How it fails: no realistic path. The tests force the order of the requests instead of relying on timing.
- What would close the gap: nothing needed.

#### Invariant: Lock waits are bounded
- What a test would do: hold one lock and expect a failure (A102, C46, C51).
- What differs in production: a label delete can wait for many boards one after the other, each up to 5 seconds, while it holds the label lock and a pool connection.
- How it fails: every single wait stays under the limit, the tests are green, and the connection is still held far longer than 5 seconds.
- What would close the gap: the limit per lock is settled (D14). The shared effect belongs in the risk list, see S1.

#### Invariant: Rejected requests change nothing
- What a test would do: A23, A30, A32, A41, A48, and the failure injections C48-C50.
- What differs in production: nothing relevant. The integration tests use real transactions.
- How it fails: no realistic path found.
- What would close the gap: nothing needed.

## Assumptions safe to leave implicit

| Assumption | Where it is implied | Why it is safe |
|---|---|---|
| Writes run at `READ COMMITTED`, so reads after a granted lock see what the previous writer committed | design.md > Locks, second read in `LabelService.delete` | Postgres default, stated in the archived `be-boards` design, and no datasource setting changes it. C52, C53, C55 and C58 cover the effect. |
| The controller's lookup before validation leaves no stale entities for the locked read | design.md > Request flow | `open-in-view: false` is set in `application.yaml`, so each service call has its own persistence context. |
| Constraint annotations on list entries reach the bytecode | design.md > Changes to `:common`; task 2.2 | `-Xemit-jvm-type-annotations` is already set in `KotlinJvmConventionPlugin`. C15 fails if it is missing. |
| "Ascending ID order" means the same thing to everyone, although Java compares UUIDs as signed and Postgres as unsigned | design.md > Locks | Only a label delete locks several boards, always in service code. Only `lockAllByIdsAndOwnerId` locks several labels, always in one query. Each kind uses one ordering. A later change that locks several boards has to use the same Java order. |
| A card's whole label set fits in one request | cards > labelIds replaces the label set; D13 (no limit) | The 256 KB body limit leaves room for roughly 6,500 IDs. Larger bodies get 413 under shared `api-conventions`, and the proposal lists that dependency. |
| A 10,000-emoji description fits the body limit | cards > Description at and over the limit | Even fully escaped JSON is about 120 KB. `varchar(10000)` counts characters, not bytes. |
| Clients don't repeat a create or move whose response was lost | cards > Create a card, Move a card | Shared `api-conventions` "Retries after a lost response" forbids automatic POST repeats and says the API has no idempotency keys. |
| "The time of the request" means the moment the last lock is granted | cards > Card changes move updated times; labels > Deleting a label removes it from cards | design.md > Card operations says so, and C47 tests it. Existing board and column writes work the same way. |
| The system clock doesn't run backwards | Board list order after card changes | Only display times and list order depend on it. Positions, numbers and conflict handling don't. `backend-time` already defines the clock. |
| A full board returned by a rename is consistent without `REPEATABLE_READ` | boards > A full board embeds its cards; design.md > Board and label operations | The rename holds the board lock, which blocks every card and column write and any label delete that affects this board. Only a label rename can happen in between, and labels are read in one query. |
| Old and new versions never run at the same time | New `last_card_number` column, changed label delete | design.md > Migration Plan: nothing is deployed. The database default also covers inserts by old code. |
| A waiting label delete or card write can hold a pool connection for seconds | design.md > Locks | Same accepted trade-off as in the `be-boards` design. Each wait is bounded, and the new design says the total can be longer. |

## New abstractions

| Abstraction | Verdict |
|---|---|
| `Card`, `CardChanges` | Fine as is. Same shape as `Column`/`Label` and `LabelChanges`. |
| `BoardSummary` | Fine as is. Carries the count without putting it on `Board`. |
| `Board.lastCardNumber` | Fine as is. Reason and rejected alternatives are in "Numbering". |
| `BoardWithColumns.cards` (flat list) | Fine as is. Grouping happens in one mapper. |
| `List<Label>.sortedByName()` | Fine as is. Takes over the sort now inline in `LabelService.list`, which then uses it. |
| `CardRepository` / `JpaCardRepository` | Fine as is. One implementation, but the layer rules require the interface and the fakes use it. |
| `LabelRepository.findAllByIdsAndOwnerId` and `lockAllByIdsAndOwnerId` | Fine as is. The check before validation shouldn't lock; the write must. |
| `CardService`, including `requireLabels` | Fine as is. `requireLabels` is explained in "Request flow". |
| `CardController`, card DTOs and mappers, `CardNotFoundException` | Fine as is. They follow the column and label patterns. |
| `BoardColumnDto` | Fine as is. Required by D8. |
| `wellFormedLabelIds()`, `wellFormedColumnId()` | Fine as is. `parseCanonicalUuid` in `:common` already does the parsing. |
| `CardEntity`, `CardLabelEntity` with `@IdClass` | Fine as is. `@ManyToMany` is rejected with a reason. |
| `EntityManager.limitLockWait(timeout)` | Fine as is. Moves existing code and has two callers. |
| `@Required` on type arguments | Fine as is. The other `:common` constraints already allow it. |
| `List<BoardSummary>.toBoardListDto()` | Implied but not named. See D1. |
| `nullable` clearing on array items | Challenge. See D2. Nothing is lost by dropping it. |

## Coverage

- Artifacts reviewed: `proposal.md`, `specs/boards/spec.md`, `specs/cards/spec.md`, `specs/labels/spec.md`, `design.md`, `tasks.md`, `tests.md`, with `decisions.md` as the record of settled choices
- Missing artifacts: none
- Testability: 25 requirements, 107 scenarios and 163 planned tests checked. Findings touch 7 requirements and 4 existing scenarios
- Security: 7 trust boundaries and 7 invariants. The sizes in S1 and S2 are estimates
- Hidden assumptions: device platform, time zones, device permissions, battery and disk don't apply. This reviewer read `specs/boards/spec.md` and `tests.md` only in part
- Design contract: code mode. Compared with the project rules, 4 main specs, the shared specs the proposal cites, and the `:board` and `:common` sources. The reviewer counted 21 requirements; there are 25
- No reviewer ran a build, a test or the document generation
- Reviewers that did not complete: none
- Findings dropped because their evidence did not exist: 0
- Findings dropped because they challenged decisions.md: 0
- Severities changed in the merge: none

## Applied changes

- Files changed: `proposal.md`, `design.md`, `tasks.md`, `tests.md`, `specs/boards/spec.md`, `specs/cards/spec.md`, `specs/labels/spec.md`
- Validation: `openspec validate be-cards --strict` passes
- Stale non-standard artifacts the user chose not to update: none
- Contradictions with decisions.md: none. D14 names the 500 at the lock timeout only for the label delete. A1 extends it to label updates and card updates with labels, and `decisions.md` doesn't record that
- Accepted risks: none
