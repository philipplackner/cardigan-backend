# cards Specification

## Purpose

Defines the backend's card endpoints and their request and response bodies, how cards are numbered, moved and labeled, when a card change moves updated times, and how cards behave under concurrent requests, on top of the shared specs `domain-card` and `domain-ordering`.

## Requirements

### Requirement: Card representation
A card in a response SHALL have exactly the fields `id`, `columnId`, `number`, `title`, `description`, `labels`, `position`, `createdAt` and `updatedAt`. `labels` SHALL hold each label in the representation of `labels`, in the order of shared `domain-card` ("Card labels are a set sorted by name"). No field SHALL be nullable or absent. Every endpoint that returns cards SHALL use this representation.

#### Scenario: New card body
- **WHEN** the first card of a board is created with the title `Fix login` at `2026-12-16T09:15:30.123Z` in an empty column
- **THEN** the body has exactly `id` (a lowercase UUID), `columnId` (the column's `id`), `number` `1`, `title` `Fix login`, `description` `""`, `labels` `[]`, `position` `0`, and `createdAt` and `updatedAt` `2026-12-16T09:15:30.123Z`

#### Scenario: Labels are full label objects in name order
- **WHEN** a card carries the labels `frontend`, `Bug` and `api`
- **THEN** `labels` holds `api`, `Bug`, `frontend` in that order, each with exactly `id`, `name`, `color`, `createdAt` and `updatedAt`

#### Scenario: Renamed label
- **WHEN** a label carried by a card is renamed from `Bug` to `Zebra` and the card is requested again
- **THEN** the card's `labels` shows the name `Zebra` at its new sorted place, and the card's `updatedAt` is unchanged

### Requirement: Create a card
`POST /api/v1/boards/{boardId}/columns/{columnId}/cards` SHALL create a card from the required field `title` and SHALL return 201 with the card. The card SHALL get the position after the column's last card, an empty description and no labels. `createdAt` and `updatedAt` SHALL both be the time of creation. The request SHALL have no other field.

#### Scenario: Card appended
- **WHEN** a user sends `{ "title": "  Fix login " }` for a column with two cards
- **THEN** the response is 201 with `title` `Fix login` and `position` `2`

#### Scenario: Other fields in the body are ignored
- **WHEN** a user sends `{ "title": "Fix login", "description": "x", "position": 0, "number": 99, "labelIds": ["<id of an own label>"] }` for a column with two cards in a board whose highest assigned number is 2
- **THEN** the response is 201 with `description` `""`, `labels` `[]`, `position` `2` and `number` `3`

#### Scenario: Missing title
- **WHEN** a user sends `{}`
- **THEN** the response is 400 `VALIDATION_FAILED` with exactly the field error `title` `REQUIRED`, and no card is stored

#### Scenario: Title at and over the limit
- **WHEN** a user sends a title of normalized length 200, and then one of 201
- **THEN** the first response is 201, and the second is 400 `VALIDATION_FAILED` with `title` `TOO_LONG` with `max` 200

#### Scenario: Line break in the title
- **WHEN** a user sends the title `"a\nb"`
- **THEN** the response is 400 `VALIDATION_FAILED` with `title` `INVALID_CHARACTER`

#### Scenario: No token
- **WHEN** a client calls the endpoint without a token
- **THEN** the response is 401 `UNAUTHENTICATED`

### Requirement: Card numbers count up per board
A new card SHALL get the number that is one higher than the highest number ever assigned in its board, starting at 1. Deleting cards or their columns and moving cards SHALL NOT change which number comes next. A rejected create SHALL NOT use up a number.

#### Scenario: Numbers across columns
- **WHEN** a user creates a card in one column of a new board and then one in another column of it
- **THEN** the cards have the numbers 1 and 2

#### Scenario: Newest card deleted
- **WHEN** the cards 1 to 4 exist, card 4 is deleted and a card is created
- **THEN** the new card has the number 5

#### Scenario: Column with the newest cards deleted
- **WHEN** a board has card 1 in one column and the cards 2 and 3 in another, that other column is deleted, and a card is created in the first column
- **THEN** the new card has the number 4

#### Scenario: Each board counts for itself
- **WHEN** a user has a board with three cards and creates the first card in a second board
- **THEN** that card has the number 1

#### Scenario: Rejected create
- **WHEN** a board has card 1, a create with an empty title is rejected, and a valid create follows
- **THEN** the new card has the number 2

#### Scenario: Number stays after board and column changes
- **WHEN** a board has card 1, the board is renamed, a column is added, and a card is created
- **THEN** the new card has the number 2

#### Scenario: Duplicate written past the application
- **WHEN** a second card row with the same board and number is inserted directly into the database
- **THEN** the database rejects it

### Requirement: Get a card
`GET /api/v1/boards/{boardId}/cards/{cardId}` SHALL return 200 with the card. The backend SHALL NOT offer an endpoint that lists cards on their own.

#### Scenario: Card loaded
- **WHEN** a user requests a card of their board
- **THEN** the response is 200 and equals the entry for that card in the full board

#### Scenario: No card list endpoint
- **WHEN** an authenticated user sends a GET to `/api/v1/boards/{boardId}/cards` for their own board
- **THEN** the response is 404 `ROUTE_NOT_FOUND`

### Requirement: Update a card
`PATCH /api/v1/boards/{boardId}/cards/{cardId}` SHALL change the optional fields `title`, `description` and `labelIds` of a card and SHALL return 200 with the card. A field sent as `null` SHALL produce the field error `REQUIRED`. The request SHALL have no other field, so `columnId`, `position` and `number` SHALL be ignored. All sent fields SHALL be stored together or not at all.

#### Scenario: Title only
- **WHEN** a card has a description and a label, and one minute after its creation a user sends `{ "title": " Fix logout " }`
- **THEN** the response is 200 with `title` `Fix logout`, the unchanged `description`, `labels`, `number`, `position`, `columnId` and `createdAt`, and `updatedAt` set to the time of the request

#### Scenario: Multi-line description
- **WHEN** a user sends `{ "description": " a\r\nb\tc " }`
- **THEN** the response is 200 with `description` `"a\nb\tc"`

#### Scenario: Description removed
- **WHEN** a card has a description and a user sends `{ "description": "  " }`
- **THEN** the response is 200 with `description` `""`

#### Scenario: Description at and over the limit
- **WHEN** a user sends a description of 10,000 emoji of one code point each, and then one of 10,001
- **THEN** the first response is 200 with the full description, and the second is 400 `VALIDATION_FAILED` with `description` `TOO_LONG` with `max` 10000

#### Scenario: Null fields
- **WHEN** a user sends `{ "title": null, "description": null, "labelIds": null }`
- **THEN** the response is 400 `VALIDATION_FAILED` with exactly the field errors `description`, `labelIds` and `title`, each `REQUIRED`, and the card is unchanged

#### Scenario: One invalid field
- **WHEN** a user sends a valid `title`, valid `labelIds` and a `description` of normalized length 10,001
- **THEN** the response is 400 `VALIDATION_FAILED`, and the card's title, description and labels are unchanged

#### Scenario: Fields that can't be changed
- **WHEN** a user sends `{ "title": "Fix logout", "columnId": "<another column>", "position": 0, "number": 99 }` for card 3 at position 2
- **THEN** the response is 200 with `title` `Fix logout` and the unchanged `columnId`, `position` `2` and `number` `3`

### Requirement: labelIds replaces the label set
`labelIds` in a card update SHALL be the complete set of labels the card carries afterwards. An empty array SHALL remove all labels. An ID that appears several times, in any letter case, SHALL count once. Labels of the authenticated user SHALL be accepted on cards of every board they own.

#### Scenario: Set replaced
- **WHEN** a card carries `Bug` and `api` and a user sends the IDs of `api` and `frontend`
- **THEN** the response is 200 and `labels` holds `api` and `frontend`

#### Scenario: All labels removed
- **WHEN** a card carries two labels and a user sends `{ "labelIds": [] }`
- **THEN** the response is 200 with `labels` `[]`, and both labels are still in the label list

#### Scenario: Duplicate IDs
- **WHEN** a user sends the ID of `Bug` twice, once in lowercase and once in uppercase
- **THEN** the response is 200 and `labels` holds `Bug` once

#### Scenario: Same label on two boards
- **WHEN** a user attaches their label `Bug` to a card on each of their two boards
- **THEN** both responses are 200 and both cards carry `Bug`

#### Scenario: Many labels
- **WHEN** a user sends the IDs of 100 of their labels
- **THEN** the response is 200 and `labels` holds all 100

### Requirement: Invalid entries in labelIds
An entry of `labelIds` that is not a UUID in the canonical form SHALL produce the field error `INVALID_FORMAT`, and a `null` entry SHALL produce `REQUIRED`, each with the entry's index in `field`. A well-formed ID that names no label of the authenticated user SHALL produce 404 `NOT_FOUND`, reported before any field error. In every case nothing SHALL change.

#### Scenario: Malformed entry
- **WHEN** a user sends `labelIds` with two IDs of own labels followed by `nope`
- **THEN** the response is 400 `VALIDATION_FAILED` with the field error `{ "field": "labelIds[2]", "code": "INVALID_FORMAT" }`, and the card's labels are unchanged

#### Scenario: Null entry
- **WHEN** a user sends `{ "labelIds": [null] }`
- **THEN** the response is 400 `VALIDATION_FAILED` with the field error `labelIds[0]` `REQUIRED`

#### Scenario: Another user's label
- **WHEN** user B sends `{ "title": "X", "labelIds": ["<user A's label>"] }` for their own card
- **THEN** the response is 404 `NOT_FOUND`, and the card's title and labels are unchanged

#### Scenario: Deleted label
- **WHEN** a user sends the ID of a label they deleted before
- **THEN** the response is 404 `NOT_FOUND`, identical to the response for a card that does not exist

#### Scenario: Unknown label and invalid title
- **WHEN** a user sends an empty `title` and `labelIds` with an ID that names no label
- **THEN** the response is 404 `NOT_FOUND`

### Requirement: Move a card
`POST /api/v1/boards/{boardId}/cards/{cardId}/move` SHALL move a card to the required `position` in the column named by the required `columnId`, and SHALL return 200 with an object whose only field `cards` holds the cards of both columns. The source column's cards SHALL come first, then the target column's, each in position order. When `columnId` is the card's current column, `cards` SHALL hold that column's cards once.

#### Scenario: Move within the column
- **WHEN** a column has the cards A, B, C and a user moves A to position 2 in it
- **THEN** the response is 200 and `cards` holds exactly B, C, A with the positions 0, 1, 2

#### Scenario: Move into the middle of another column
- **WHEN** column X has the cards A, B, C, column Y has D, E, and a user moves B to position 1 in Y
- **THEN** `cards` holds A, C with the positions 0, 1 and the `columnId` of X, then D, B, E with the positions 0, 1, 2 and the `columnId` of Y

#### Scenario: Move to the end of another column
- **WHEN** column Y has three cards and a card of X is moved to position 3 in Y
- **THEN** the card is last in Y at position 3

#### Scenario: Only card into an empty column
- **WHEN** column X has only card A, column Y is empty, and A is moved to position 0 in Y
- **THEN** `cards` holds exactly A with the `columnId` of Y and the position 0, and X has no cards in the full board

#### Scenario: Identity is kept
- **WHEN** a card with a description and labels is moved to another column
- **THEN** its `id`, `number`, `title`, `description`, `labels` and `createdAt` are unchanged

#### Scenario: Other columns are untouched
- **WHEN** a board has a third column with cards and a card is moved between the other two
- **THEN** the third column's cards are not in the response and keep their positions

### Requirement: Move validation
The valid range of `position` SHALL be 0 to n-1 within the card's current column with n cards and 0 to n for another column with n cards, as the columns are when the move is applied. An `OUT_OF_RANGE` field error SHALL carry that `min` and `max`. A missing or `null` `columnId` or `position` SHALL produce `REQUIRED`, and a `columnId` that is not a canonical UUID SHALL produce `INVALID_FORMAT`. The range SHALL be checked only when no other field is broken. A rejected move SHALL change nothing.

#### Scenario: Position equal to the count in the same column
- **WHEN** a card in a column of 3 cards is moved to position 3 in it
- **THEN** the response is 400 `VALIDATION_FAILED` with the field error `{ "field": "position", "code": "OUT_OF_RANGE", "min": 0, "max": 2 }`, and no position or timestamp changes

#### Scenario: Position over the count in another column
- **WHEN** a card is moved to position 4 in another column with 3 cards
- **THEN** the field error for `position` is `OUT_OF_RANGE` with `min` 0 and `max` 3, and both columns are unchanged

#### Scenario: Empty target column
- **WHEN** a card is moved to position 1 in an empty column
- **THEN** the field error for `position` is `OUT_OF_RANGE` with `min` 0 and `max` 0

#### Scenario: Negative and huge positions
- **WHEN** a card in a column of 3 cards is moved within it to position -1, and then to 99999999999999999999
- **THEN** both responses are 400 with `position` `OUT_OF_RANGE` with `min` 0 and `max` 2

#### Scenario: Empty body object
- **WHEN** a user sends `{}` to the move endpoint
- **THEN** the response is 400 `VALIDATION_FAILED` with exactly the field errors `columnId` `REQUIRED` and `position` `REQUIRED`

#### Scenario: Malformed column ID in the body
- **WHEN** a user sends `{ "columnId": "abc", "position": -1 }`
- **THEN** the response is 400 `VALIDATION_FAILED` with exactly the field error `columnId` `INVALID_FORMAT`

#### Scenario: Position of another type
- **WHEN** a user sends `"position": "a"` with a valid `columnId`
- **THEN** the response is 400 `MALFORMED_REQUEST`

#### Scenario: Target column not found
- **WHEN** a user moves a card to a `columnId` that names no column, a column of another of their boards, or another user's column, with the position -1
- **THEN** each response is 404 `NOT_FOUND`, and no position changes in any board

#### Scenario: Target column shrinks while the move waits
- **WHEN** column Y has two cards, one of them is deleted, and a move of a card of X to position 2 in Y waits for that delete
- **THEN** the move is rejected with `position` `OUT_OF_RANGE` with `min` 0 and `max` 1, and X and Y have dense positions

### Requirement: Delete a card
`DELETE /api/v1/boards/{boardId}/cards/{cardId}` SHALL permanently delete a card and SHALL return 204 with no body. The cards after it in its column SHALL move one position down and keep their `updatedAt`. Labels it carried SHALL NOT be deleted.

#### Scenario: Middle card deleted
- **WHEN** a column has the cards A, B, C and a user deletes B one minute after the board's last change
- **THEN** the response is 204 with an empty body, and the column holds A and C at the positions 0 and 1 with unchanged `updatedAt`, and the column's own `updatedAt` is unchanged

#### Scenario: Labels remain
- **WHEN** a card that carries the label `Bug` is deleted
- **THEN** `Bug` is still in the label list

#### Scenario: Delete twice
- **WHEN** a user deletes a card and sends the same delete again
- **THEN** the second response is 404 `NOT_FOUND`

#### Scenario: Change after delete
- **WHEN** a card was deleted and a user then sends an update, a move or a GET for it
- **THEN** each response is 404 `NOT_FOUND`, the card does not exist, and no position or timestamp in the board changes

### Requirement: Cards are deleted with their column or board
Deleting a column SHALL delete its cards, and deleting a board SHALL delete all its cards. The database itself SHALL remove the cards when the column or board row is removed. Labels and the cards of other columns and boards SHALL NOT change.

#### Scenario: Column with cards deleted
- **WHEN** a column with three cards, one of them with a label, is deleted
- **THEN** the response is 204, each of the three cards is 404 `NOT_FOUND`, the cards in the other columns are unchanged, and the label is still in the label list

#### Scenario: Board with cards deleted
- **WHEN** a board with cards that carry labels is deleted
- **THEN** the response is 204, no card of that board is stored, and the labels are still in the label list

#### Scenario: Rows removed directly
- **WHEN** a column row or a board row with cards that carry labels is deleted directly in the database
- **THEN** its card rows and their label attachments are gone, and the label rows remain

### Requirement: Card changes that change nothing
A card update whose values equal the stored ones after normalization, one whose `labelIds` names exactly the labels the card carries in any order, an empty PATCH, and a move to the card's current column and position SHALL return 200 with the current data. They SHALL change neither the card's nor the board's `updatedAt`.

#### Scenario: Same values again
- **WHEN** one minute after the board's last change a user sends the card's current title with surrounding spaces, its current description, and its label IDs in another order
- **THEN** the response is 200 with the unchanged card, and the card's and the board's `updatedAt` are unchanged

#### Scenario: Empty patch
- **WHEN** a user sends `{}` one minute after the board's last change
- **THEN** the response is 200 with the unchanged card, and the board's `updatedAt` is unchanged

#### Scenario: Move to the current place
- **WHEN** a card is at position 1 of a column with 3 cards and a user moves it to position 1 of that column one minute after the board's last change
- **THEN** the response is 200 with the column's 3 unchanged cards, and no card's and not the board's `updatedAt` changes

#### Scenario: One of several fields differs
- **WHEN** a user sends the current title and a new description one minute after the board's last change
- **THEN** the card's and the board's `updatedAt` are the time of the request

### Requirement: Card changes move updated times
A card create, an effective update, an effective move and a delete SHALL set the board's `updatedAt` to the time of the request. An effective update and a move to another column SHALL also set the card's `updatedAt` to that time. A move within the column SHALL NOT change the card's `updatedAt`. No card change SHALL change the `updatedAt` of another card or of a column.

#### Scenario: Create
- **WHEN** a user creates a card one minute after the board's last change
- **THEN** the board's `updatedAt` equals the card's `createdAt`, and the column's `updatedAt` is unchanged

#### Scenario: Labels changed
- **WHEN** a user sends only `labelIds` with a different set one minute after the board's last change
- **THEN** the card's and the board's `updatedAt` are the time of the request, and no column's `updatedAt` changes

#### Scenario: Move within the column
- **WHEN** a card is moved to another position in its column one minute after the board's last change
- **THEN** the board's `updatedAt` is the time of the move, and no card's and no column's `updatedAt` changes

#### Scenario: Move to another column
- **WHEN** a card is moved to another column one minute after the board's last change
- **THEN** the moved card's and the board's `updatedAt` are the time of the move, and the `updatedAt` of every other card and of both columns is unchanged

#### Scenario: Card change reorders the board list
- **WHEN** a user creates board A, then board B, and then deletes a card of A
- **THEN** the board list returns A before B

### Requirement: A change that waited uses the time after its wait
When a card request has to wait for another change to the same board or label, the time of the request SHALL be the time after that wait ended.

#### Scenario: Change that waited
- **WHEN** a card create waits for the board's row lock, and the clock moves one minute forward before the lock is released
- **THEN** the card's `createdAt` and the board's `updatedAt` are the later time

### Requirement: Card writes on one board run one after the other
Card creates, updates, moves and deletes on one board SHALL be applied one after the other, together with that board's column changes, each on the result of the one before. After any number of simultaneous requests, every column's card positions SHALL be exactly 0 to n-1, each used once, and no two cards of the board SHALL share a number. A move SHALL be stored in both columns or not at all.

#### Scenario: Simultaneous creates
- **WHEN** ten creates for one empty board arrive at the same time, five for each of two columns
- **THEN** all ten return 201, the cards have the numbers 1 to 10, each once, and each column has the positions 0 to 4, each once

#### Scenario: Opposite moves at the same time
- **WHEN** the columns X and Y have three cards each, and a card of X is moved to position 0 in Y while a card of Y is moved to position 0 in X
- **THEN** both moves return 200, each column has three cards, and both have the positions 0, 1, 2

#### Scenario: Move and column delete at the same time
- **WHEN** a card is moved from column X to Y while Y is deleted
- **THEN** the column delete returns 204, and the result is one of exactly two: the move returned 200 and the card was deleted with Y, or the move returned 404 and the card is still in X; in both cases X has dense positions

#### Scenario: Failure during a move
- **WHEN** storing the moved card fails after positions in the source column were changed
- **THEN** the move fails, and both columns and the board are as before

#### Scenario: Update of different fields at the same time
- **WHEN** one request changes a card's title while another changes its description
- **THEN** both return 200, and the card has the new title and the new description

#### Scenario: Lock wait ends at the timeout
- **WHEN** a transaction holds a board's row lock longer than the configured lock timeout and a card create for that board arrives
- **THEN** the create fails once the timeout has passed, and no card is stored and no number is used up

### Requirement: Cards are reachable only through their own board
Every card endpoint SHALL first resolve `boardId` for the authenticated user and then the column or card within that board. A board, column or card that belongs to another user, does not exist, or has a malformed ID in the path, and one addressed under a board it does not belong to, SHALL produce the same 404 `NOT_FOUND`, reported before field validation. Nothing SHALL change.

#### Scenario: Another user's card
- **WHEN** user B sends a GET, PATCH, move or DELETE for user A's board and card IDs
- **THEN** each response is 404 `NOT_FOUND`, identical to the response for IDs that never existed, and user A's card is unchanged

#### Scenario: Another user's card under an own board
- **WHEN** user B sends a GET, PATCH, move or DELETE for user A's card ID under the path of user B's own board
- **THEN** each response is 404 `NOT_FOUND`, and user A's card is unchanged

#### Scenario: Card under the wrong own board
- **WHEN** a user owns the boards X and Y and sends a GET, PATCH, move or DELETE for a card of X under the path of Y
- **THEN** each response is 404 `NOT_FOUND`, and the card is unchanged

#### Scenario: Create in a column of another board
- **WHEN** a user sends a create for a column of board X under the path of board Y, or for another user's column
- **THEN** each response is 404 `NOT_FOUND`, and no card is stored

#### Scenario: Malformed card ID
- **WHEN** a user sends a GET to `/api/v1/boards/{boardId}/cards/abc` for their own board
- **THEN** the response is 404 `NOT_FOUND`

#### Scenario: Missing card and invalid body
- **WHEN** a user sends a PATCH with an empty title for a card ID that names no card
- **THEN** the response is 404 `NOT_FOUND`

### Requirement: No limit on the number of cards
The backend SHALL NOT limit how many cards a column or board has.

#### Scenario: Many cards
- **WHEN** a user creates a card in a column that already has 500 cards and then loads the board
- **THEN** the create returns 201 with `position` `500`, and the full board holds all 501 cards

### Requirement: Card operations in the API document
The OpenAPI document SHALL list the card operations under the tag `Cards` with the operationIds `createCard`, `getCard`, `updateCard`, `moveCard` and `deleteCard`, each documenting 404 `NOT_FOUND`. `createCard`, `updateCard` and `moveCard` SHALL document 400 with the codes `VALIDATION_FAILED` and `MALFORMED_REQUEST`.

#### Scenario: Operations and tag
- **WHEN** the snapshot is inspected
- **THEN** the five card operations exist at the paths of this spec with those operationIds, each with exactly the tag `Cards`

#### Scenario: Error statuses
- **WHEN** the responses of the card operations in the snapshot are inspected
- **THEN** `createCard` documents exactly 201, 400, 401, 404, 413, 415 and 500, `getCard` 200, 401, 404 and 500, `updateCard` and `moveCard` 200, 400, 401, 404, 413, 415 and 500, and `deleteCard` 204, 401, 404 and 500

#### Scenario: Response schemas
- **WHEN** the card response schemas are inspected
- **THEN** every property of the card and the card list is required, none is nullable, `id` and `columnId` have the format `uuid`, `number` and `position` are integers with the format `int32`, and `labels` is an array of the label schema of the label endpoints

#### Scenario: Request schemas
- **WHEN** the card request schemas are inspected
- **THEN** the create request has only `title` and requires it, the update request has exactly `title`, `description` and `labelIds` and requires nothing, the move request has exactly `columnId` (format `uuid`) and `position` (type `integer`) and requires both, `labelIds` is an array of strings with the format `uuid`, and no property or array item is nullable
