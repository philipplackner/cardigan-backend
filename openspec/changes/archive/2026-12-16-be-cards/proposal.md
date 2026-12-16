# Proposal

## Why

Boards, columns and labels exist, but there are no cards, so the core of the Kanban app is missing. `be-import-export`, `mob-cards-connect` and `web-cards-connect` wait for this change (breakdown chunk `be-cards`). See `decisions.md` for every settled choice.

## What Changes

- Five protected endpoints with the tag `Cards` (D1, D13):
  - `POST /api/v1/boards/{boardId}/columns/{columnId}/cards` (`createCard`) creates a card from `title` at the bottom of the column and returns 201 with it (D6).
  - `GET /api/v1/boards/{boardId}/cards/{cardId}` (`getCard`) returns the card.
  - `PATCH /api/v1/boards/{boardId}/cards/{cardId}` (`updateCard`) changes `title`, `description` and the label set (`labelIds`) and returns 200 with the card (D2).
  - `POST /api/v1/boards/{boardId}/cards/{cardId}/move` (`moveCard`) takes `columnId` and `position` and returns 200 with `{ "cards": [...] }`, all cards of the source and target column (D5, D11).
  - `DELETE /api/v1/boards/{boardId}/cards/{cardId}` (`deleteCard`) returns 204.
- A card has `id`, `columnId`, `number`, `title`, `description`, `labels`, `position`, `createdAt` and `updatedAt`. Its labels are full label objects sorted by name (D4, D7).
- Card numbers count up per board and are never reused.
- The full board (`getBoard`, `createBoard`, `updateBoard`) returns `cards` inside each column, descriptions included (D3). The column endpoints keep returning columns without cards (D8).
- Each board list entry gets `cardCount` (D13).
- Deleting a column or board deletes its cards.
- Deleting a label removes it from all cards and moves the updated time of those cards and their boards (D9). The delete waits for the lock of every affected board and fails with 500 when a wait reaches the lock timeout (D14).
- Card updates with labels, and label updates and deletes, wait for a running change of the same label at most as long as the lock timeout, and then fail with 500. Label renames had no limit before.
- All card writes run under the board lock, so numbers stay unique and positions dense under concurrent requests (D10).
- Changes that change nothing move no updated time (D13).
- New tables `cards` and `card_labels` and a new column `boards.last_card_number` in `board_service`. No Flyway migration yet.
- In `:common`, `@Required` can also be put on list entries, so a `null` in `labelIds` is reported as `REQUIRED`.
- `openapi.json` gets the five operations and the new schemas. Nothing is removed or renamed.

Not in this change: import/export, the baseline migration, server-side search, changes to the shared specs or client repos.

## Shared requirements implemented or depended on

| Spec | Requirement | How |
|---|---|---|
| `domain-card` | Cards have a backend-assigned identifier | Implemented |
| `domain-card` | A card stays in one board | Implemented. A target column in another board is 404 |
| `domain-card` | Card title | Implemented |
| `domain-card` | Card description | Implemented |
| `domain-card` | Card number is unique per board and never reused | Implemented, except for imported cards (`be-import-export`) |
| `domain-card` | Card display ID | Supported: `number` on the card and `key` on the board. Clients build the display ID |
| `domain-card` | Display ID is not a card's identity | Implemented: cards are addressed by UUID only |
| `domain-card` | Card labels are a set sorted by name | Implemented |
| `domain-card` | Card timestamps | Implemented |
| `domain-column` | Deleting a column removes its cards | Card part implemented |
| `domain-board` | Board timestamps | Card part implemented |
| `domain-board` | Deleting a board removes its content | Card part implemented |
| `domain-label` | Labels are shared across a user's boards | Implemented |
| `domain-label` | Deleting a label removes it from cards | Implemented |
| `domain-ordering` | Cards have dense positions in their column | Implemented |
| `domain-ordering` | Order is defined only by positions | Implemented for cards |
| `domain-ordering` | Concurrent changes resolve as last write wins | Implemented for cards |
| `domain-ordering` | Changes to a deleted card are not found | Implemented |
| `domain-user` | Other users' data is treated as not found | Implemented for cards |
| `text-length` | Text is normalized before validation | Used for `title` and `description` |
| `text-length` | Length is counted in Unicode code points | Used for `title` and `description` |
| `text-length` | Invalid characters are rejected | Used, with line breaks and tabs allowed in `description` |
| `text-length` | Backend rejects text outside its length limits | Used |
| `text-length` | Backend stores and returns normalized text | Implemented for cards |
| `api-conventions` | Changes within a version are additive | Kept: only new operations, schemas and response fields |
| `api-conventions` | Malformed path identifiers are not found | Used for `cardId` |
| `api-conventions` | Documented fields are always present | Implemented, including an empty description and empty labels |
| `api-conventions` | Null values | No card field is nullable |
| `api-conventions` | Updates are partial | Implemented for cards |
| `api-conventions` | Null and empty updates | Implemented for cards |
| `api-conventions` | Success status codes and bodies | Implemented |
| `api-conventions` | Deleting a missing resource is not found | Implemented |
| `api-conventions` | Move target is the final position | Implemented for cards |
| `api-conventions` | Move responses contain all affected items | Implemented for cards |
| `api-conventions` | Board list order | Depended on: card changes move a board to the front |
| `api-conventions` | Label list order | Used for the labels of a card |
| `api-conventions` | Request body size limit | Depended on |
| `api-errors` | Field errors identify the field and rule | Implemented, including `labelIds[2]` |
| `api-errors` | Limit errors carry the limit | Implemented for `title`, `description` and `position` |
| `api-errors` | Validation errors report all broken fields | Used |
| `api-errors` | Other users' data is not found, never forbidden | Implemented, including label and column IDs in the body |
| `api-errors` | Error precedence | Parsing, then 404, then field validation |
| `api-auth-tokens` | Protected requests use a bearer access token | All five endpoints are protected |

## Capabilities

### New Capabilities

- `cards`: the backend's card endpoints and their bodies, numbering, label changes, moves, when a card change moves updated times, behavior under concurrent requests, and card isolation between users.

### Modified Capabilities

- `boards`: the full board's columns carry their cards, and board list entries carry `cardCount`.
- `labels`: deleting a label removes it from cards and moves the updated times of those cards and their boards. Waits for a label's lock are bounded.

`board-columns` doesn't change: its column representation stays without cards (D8). That a column delete removes its cards is specified in `cards`.

## Impact

- **Code**: `:board` (card domain model, service, controller, DTOs, mappers, entities, repositories; changes to the board read paths and the label delete). `:common` (`@Required` on list entries). `:app` (E2E tests, snapshot).
- **API**: five new operations and the schemas `CardDto`, `CardListDto`, `BoardColumnDto`, `CreateCardRequest`, `UpdateCardRequest` and `MoveCardRequest`. `BoardDto.columns` uses `BoardColumnDto`, which is `ColumnDto` plus `cards`. `BoardSummaryDto` gets `cardCount`. Additive on the wire.
- **Dependencies**: none new.
- **Database**: tables `board_service.cards` and `board_service.card_labels`, column `board_service.boards.last_card_number` with the default 0. Dev creates them through `ddl-auto: update`. They become part of the baseline migration before the first production deploy.
- **Clients**: `mob-cards-connect` and `web-cards-connect` generate from the new `openapi.json`. Mobile has to pass the board ID with every card call. A 404 on a card update can mean that the card or one of the labels is gone. Both drag & drop changes rely on the move endpoint later, not now.
- **Other chunks**: `be-import-export` builds on the card model and sets `last_card_number` to the highest imported number.
- **Project rules**: `AGENTS.md` (current state).
