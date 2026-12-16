# Decisions: be-cards

Confirmed with Philipp Lackner on 2026-12-16, through the "OpenSpec Wave 4 cross-session proposals" planning session, which relayed the questions and answers.

**Workflow**: Test-first (careful-planning-tdd) — CRUD, numbering, moves, label changes, cascades and ownership are all observable over HTTP. Decided once for all five Wave 4 sessions.

## Summary

This change adds cards to `:board` (breakdown chunk `be-cards`): create, get, update, move and delete, with numbers that are never reused per board, dense positions within and across columns, and labels attached through the card update. The full board embeds its cards, the board list gets a card count, and deleting a label removes it from cards and moves the updated time of those cards and their boards. All card writes run under the existing board lock.

## Decisions

### D1 — Card paths
- **Question**: Under which paths do the card endpoints live?
- **Decision**: Under the board. Create with `POST /api/v1/boards/{boardId}/columns/{columnId}/cards`. Get, update and delete under `/api/v1/boards/{boardId}/cards/{cardId}`, move with `POST /api/v1/boards/{boardId}/cards/{cardId}/move`.
- **Alternatives**: Everything under the column; flat under `/api/v1/cards/{cardId}`.
- **Why**: A card changes its column but never its board, so its URL stays the same. Mobile's card calls need the board ID in addition.
- **Depends on**: —

### D2 — Changing labels
- **Question**: How does a client change the labels on a card?
- **Decision**: PATCH on the card takes an optional `labelIds` that replaces the whole set. `[]` removes all labels.
- **Alternatives**: One attach or detach call per label; an own `PUT .../labels`.
- **Why**: One atomic save that matches both clients' update model. If two devices change labels at once, the later set wins.
- **Depends on**: D1

### D3 — Description in the full board
- **Question**: Do the cards inside `GET /api/v1/boards/{boardId}` include their description?
- **Decision**: Yes.
- **Alternatives**: Leave it out and send it only with the single card.
- **Why**: Search runs on the client and matches descriptions. There is one card shape everywhere. Decided once for this change and both drag & drop and search changes.
- **Depends on**: —

### D4 — Label shape on a card
- **Question**: How do cards in responses carry their labels?
- **Decision**: As full label objects, the same shape as in the label list (`id`, `name`, `color`, `createdAt`, `updatedAt`), sorted by name.
- **Alternatives**: Short objects with `id`, `name` and `color`; only label IDs.
- **Why**: Clients can draw a card without a second request, and the API has one label schema.
- **Depends on**: —

### D5 — Move request
- **Question**: What does a card move request look like?
- **Decision**: `{ "columnId": "...", "position": n }`. Both fields are always required, also for a move within the column.
- **Alternatives**: `columnId` optional, meaning the current column.
- **Why**: The result never depends on which column the backend thinks the card is in.
- **Depends on**: D1

### D6 — Create fields
- **Question**: Which fields does the request to create a card accept?
- **Decision**: Only `title`.
- **Alternatives**: Also optional `description` and `labelIds`.
- **Why**: Both clients create cards through quick add with a title. More fields can be added later without a breaking change.
- **Depends on**: —

### D7 — Card fields
- **Question**: Which fields does a card have in responses?
- **Decision**: `id`, `columnId`, `number`, `title`, `description`, `labels`, `position`, `createdAt`, `updatedAt`. No `displayId` and no `boardId`.
- **Alternatives**: Also `displayId`; no `columnId`.
- **Why**: A card that is loaded on its own has to say which column it is in. Clients build the display ID themselves.
- **Depends on**: D3, D4

### D8 — Column responses
- **Question**: Do the responses to creating, renaming and moving a column include the columns' cards?
- **Decision**: No. Those endpoints stay as they are. The full board gets its own column shape with `cards`.
- **Alternatives**: One column shape with cards everywhere.
- **Why**: Renaming or moving a column doesn't send the cards along.
- **Depends on**: —

### D9 — Label delete and boards
- **Question**: When a label is deleted, does the updated time of the boards whose cards carried it change too?
- **Decision**: Yes, for every affected board.
- **Alternatives**: No, with an exception added to shared `domain-board`.
- **Why**: Follows the shared wording: those cards changed, so their boards did. Deleting a widely used label moves its boards to the top of the list.
- **Depends on**: —

### D10 — Concurrent card changes
- **Question**: How are simultaneous card changes kept consistent, including moves between two columns?
- **Decision**: Every card write runs under the existing lock on the board's row. A move updates both columns in one transaction, all or nothing.
- **Alternatives**: Locking only the affected columns.
- **Why**: Every card write changes the board row anyway, for its updated time or the next number.
- **Depends on**: —

### D11 — Move result
- **Question**: What does a successful card move return?
- **Decision**: `{ "cards": [...] }` with the full cards of both columns: the source column's cards first, then the target column's, each in position order. A move within a column returns that column's cards once.
- **Alternatives**: A flat list with positions only; cards grouped by column.
- **Why**: One card shape everywhere.
- **Depends on**: D5, D7

### D12 — Duplicate label IDs
- **Question**: What happens when `labelIds` contains the same label twice?
- **Decision**: It counts once and the request succeeds.
- **Alternatives**: 400 with `INVALID_VALUE` on the repeated entry.
- **Why**: Same rule as for import files in shared `board-export-format`.
- **Depends on**: D2

### D13 — Proposals accepted with the final confirmation
These were not asked one by one. They were shown as proposals in the final summary, and the user accepted them.
- A new card goes to the bottom of its column. Both client interfaces already say so.
- A change that changes nothing (same values after normalization, same label set, move to the current place) returns 200 and moves no updated time. Same rule as `be-boards` D8 and `be-labels` D5.
- `cardCount` is only on the board list entries, not on the full board.
- No limit on cards per column or board, or on labels per card.
- Tag `Cards` with the operationIds `createCard`, `getCard`, `updateCard`, `moveCard` and `deleteCard`.
- `number` is a 32-bit integer in the API.
- Implementation includes the optional adversarial test pass.

### D14 — Side effects accepted with the final confirmation
- A label in `labelIds` that was deleted meanwhile gives 404 `NOT_FOUND`, the same response as for a deleted card, and nothing is saved. Clients can't tell the two apart.
- Deleting a label waits for the lock of every affected board. If one wait reaches the lock timeout (5 seconds), the delete fails with 500 and changes nothing.

### D15 — Label gone from a board while its delete waits
- **Question**: If a board's last card with a label loses that label while the deletion of the label is still waiting for that board, does the deletion still change the board's updated time?
- **Decision**: No. After all board locks are granted, the deletion checks again which boards still have the label and changes only those.
- **Alternatives**: Change the board's time anyway, with an exception in the spec.
- **Why**: Matches the spec that boards without the label don't change. Raised by the test plan and answered after the final confirmation.
- **Depends on**: D9, D10

## Settled by existing rules

Recorded here, not asked again.

- The full board embeds each column's cards, and the board list gets `cardCount` — source: `be-boards` D1, D10.
- Cards are deleted with their column or board by the database — source: `be-boards` D19.
- Title 1 to 200, single line. Description 0 to 10,000, multi-line, empty string when there is none — source: shared `domain-card` "Card title", "Card description".
- Numbers start at 1 per board, increase, and are never reused — source: shared `domain-card` "Card number is unique per board and never reused".
- A move to another column changes the card's updated time, a move within its column doesn't. Both change the board's — source: shared `domain-card` "Card timestamps", `domain-board` "Board timestamps".
- The position is the final index: 0 to n-1 within the column, 0 to n in another one, otherwise `OUT_OF_RANGE` with `min` and `max` — source: shared `api-conventions` "Move target is the final position".
- Unknown or foreign boards, columns, cards and labels are 404, in the path and in the body, before field validation — source: shared `api-errors` "Other users' data is not found, never forbidden", "Error precedence".
- A `null` field in a PATCH is `REQUIRED`, and an empty PATCH changes nothing — source: shared `api-conventions` "Null and empty updates".
- An array entry is reported by its index, such as `labelIds[2]` — source: shared `api-errors` "Field errors identify the field and rule".

## Facts

- Both clients model a card save as title, description and the full set of label IDs, and quick add as a title only — source: `CardDetail.kt` and `BoardDetailRepository.kt` in the mobile repo, `features/cards/types.ts` and `features/boards/boardView/types.ts` in the web repo.
- Mobile's `CardRepository` passes only `cardId` today — source: `CardRepository.kt` in the mobile repo.
- Text search matches title, description and card ID — source: `docs/design/DECISIONS.md` in `cardigan-shared-specs`.
- `@ValidUuid` accepts `null`, and `@Required` can't be put on list entries yet, so `[null]` in `labelIds` needs a small change in `:common` — source: `Constraints.kt`, `Validators.kt`.
- An import file can hold card numbers up to 1,000,000,000, which fits a 32-bit integer — source: shared `board-export-format` "Card numbers in the file".
- Clients send queued moves one after another and reload the board after any failed move — source: related decisions of `mobile-card-drag-drop` and `web-card-drag-drop`.

## Out of scope

- Import and export (`be-import-export`).
- The baseline Flyway migration.
- Server-side search.
- Changes to the shared specs repo or to a client repo.
- Events: nothing in this change publishes or consumes one.

## Deferred

Nothing is deferred.
