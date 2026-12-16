# Test plan: be-cards

<!-- Written by the tdd-test-designer agent from the change's planning
     artifacts only. Every test states where its expected result comes from.
     A test that asserts something no artifact states is a bug in this plan. -->

Scope: the `Workflow` line in decisions.md makes the whole change test-first.

## Conventions used below

- **Sources.** `cards`, `boards` and `labels` are the delta specs of this change. `shared x` is spec `x` in `cardigan-shared-specs`. `design` and `D<n>` are `design.md` and `decisions.md` of this change.
- **E2E** is the HTTP API in `:app`: classes that extend `BoardApiE2eTest`. Suggested classes: `CardE2eTest` (A01-A34, A49-A63, A68-A74, A79, A104), `CardMoveE2eTest` (A35-A48), `CardConcurrencyE2eTest` (A64-A67, A99-A103, A105), `BoardE2eTest` (A80-A87, A90-A92), `LabelE2eTest` (A93-A98), `OpenApiSnapshotTest` (A75-A78, A88, A89). Requests and expected bodies are written as JSON, never with the change's DTO classes.
- **Columns.** X, Y and Z are the default columns `To do`, `In progress` and `Done` of a new board. "X has A, B, C" means cards with these titles, created in this order.
- **Time.** T0 is the clock during the Arrange step. T1 is `oneMinuteLater()`, called right before Act. Every "unchanged `updatedAt`" check needs this minute, otherwise it can't fail.
- **"The board is unchanged"** means that `GET /api/v1/boards/{boardId}` before and after Act returns equal JSON, including every position and `updatedAt`.
- **404 or 400** responses are asserted with `assertProblem(code)`. Field errors are compared as whole objects, so a missing `max` or an extra field fails. Several field errors are compared in any order.
- **Held lock (E2E).** A helper opens a JDBC connection from the app's `DataSource` with auto-commit off, runs `SELECT 1 FROM board_service.boards WHERE id = ? FOR UPDATE` (or the same on `board_service.labels` or `board_service.cards`), and releases it with a rollback, also when the test fails.
- **Line-up.** To force an order between two requests: hold a lock, send the first request on another thread, poll `pg_stat_activity` until one session of this database has `wait_event_type = 'Lock'`, send the second, poll until two have it, then release. Each poll has a limit of 3 seconds, below the 5 second lock timeout (D14). The module integration tests do the same with `holdBoardLock`.
- **Stored cards in module integration tests** are read with `cardRepository.findAllByBoardId`, not with `boardService.get`, which returns cards only from task 7.3 on. This applies to "the board is unchanged" in C48, C50 and C51 too.

Scenarios that HTTP can't trigger (a direct database write, a failing card save) have only a `C` test. A shorter lock timeout than the configured 5 seconds also needs the module level.

## Coverage

| Spec > Requirement > Scenario | Tests |
|---|---|
| `cards` > Card representation > New card body | A01 |
| `cards` > Card representation > Labels are full label objects in name order | A02, C05, C06 |
| `cards` > Card representation > Renamed label | A03 |
| `cards` > Card representation (every endpoint uses it) | A16, A36, A80 |
| `cards` > Create a card > Card appended | A04 |
| `cards` > Create a card > Other fields in the body are ignored | A05 |
| `cards` > Create a card > Missing title | A06 |
| `cards` > Create a card > Title at and over the limit | A07 |
| `cards` > Create a card > Line break in the title | A08 |
| `cards` > Create a card > No token | A09 |
| `cards` > Card numbers count up per board > Numbers across columns | A10 |
| `cards` > Card numbers count up per board > Newest card deleted | A11, C18 |
| `cards` > Card numbers count up per board > Column with the newest cards deleted | A12 |
| `cards` > Card numbers count up per board > Each board counts for itself | A13 |
| `cards` > Card numbers count up per board > Rejected create | A14 |
| `cards` > Card numbers count up per board > Number stays after board and column changes | A15, C19 |
| `cards` > Card numbers count up per board > Duplicate written past the application | C40 |
| `cards` > Get a card > Card loaded | A16 |
| `cards` > Get a card > No card list endpoint | A17 |
| `cards` > Update a card > Title only | A18 |
| `cards` > Update a card > Multi-line description | A19 |
| `cards` > Update a card > Description removed | A20 |
| `cards` > Update a card > Description at and over the limit | A21 |
| `cards` > Update a card > Null fields | A22 |
| `cards` > Update a card > One invalid field | A23 |
| `cards` > Update a card > Fields that can't be changed | A24 |
| `cards` > labelIds replaces the label set > Set replaced | A25 |
| `cards` > labelIds replaces the label set > All labels removed | A26 |
| `cards` > labelIds replaces the label set > Duplicate IDs | A27, C10 |
| `cards` > labelIds replaces the label set > Same label on two boards | A28 |
| `cards` > labelIds replaces the label set > Many labels | A29 |
| `cards` > Invalid entries in labelIds > Malformed entry | A30 |
| `cards` > Invalid entries in labelIds > Null entry | A31, C14, C15 |
| `cards` > Invalid entries in labelIds > Another user's label | A32 |
| `cards` > Invalid entries in labelIds > Deleted label | A33 |
| `cards` > Invalid entries in labelIds > Unknown label and invalid title | A34 |
| `cards` > Move a card > Move within the column | A35, C20 |
| `cards` > Move a card > Move into the middle of another column | A36, C21 |
| `cards` > Move a card > Move to the end of another column | A37 |
| `cards` > Move a card > Only card into an empty column | A38 |
| `cards` > Move a card > Identity is kept | A39 |
| `cards` > Move a card > Other columns are untouched | A40 |
| `cards` > Move validation > Position equal to the count in the same column | A41 |
| `cards` > Move validation > Position over the count in another column | A42 |
| `cards` > Move validation > Empty target column | A43 |
| `cards` > Move validation > Negative and huge positions | A44, C22 |
| `cards` > Move validation > Empty body object | A45 |
| `cards` > Move validation > Malformed column ID in the body | A46 |
| `cards` > Move validation > Position of another type | A47 |
| `cards` > Move validation > Target column not found | A48 |
| `cards` > Move validation (range "as the columns are when the move is applied") | C55 |
| `cards` > Move validation > Target column shrinks while the move waits | C55 |
| `cards` > Delete a card > Middle card deleted | A49, C27 |
| `cards` > Delete a card > Labels remain | A50 |
| `cards` > Delete a card > Delete twice | A51 |
| `cards` > Delete a card > Change after delete | A52, C54 |
| `cards` > Cards are deleted with their column or board > Column with cards deleted | A53 |
| `cards` > Cards are deleted with their column or board > Board with cards deleted | A54 |
| `cards` > Cards are deleted with their column or board > Rows removed directly | C42 |
| `cards` > Card changes that change nothing > Same values again | A55, C23 |
| `cards` > Card changes that change nothing > Empty patch | A56 |
| `cards` > Card changes that change nothing > Move to the current place | A57 |
| `cards` > Card changes that change nothing > One of several fields differs | A58, C24 |
| `cards` > Card changes move updated times > Create | A59 |
| `cards` > Card changes move updated times > Labels changed | A60, C24 |
| `cards` > Card changes move updated times > Move within the column | A61 |
| `cards` > Card changes move updated times > Move to another column | A62 |
| `cards` > Card changes move updated times > Card change reorders the board list | A63 |
| `cards` > A change that waited uses the time after its wait > Change that waited | C47 |
| `cards` > Card writes on one board run one after the other > Simultaneous creates | A64 |
| `cards` > Card writes on one board run one after the other > Opposite moves at the same time | A65 |
| `cards` > Card writes on one board run one after the other > Move and column delete at the same time | A66 |
| `cards` > Card writes on one board run one after the other > Failure during a move | C49 |
| `cards` > Card writes on one board run one after the other > Update of different fields at the same time | A67 |
| `cards` > Card writes on one board run one after the other > Lock wait ends at the timeout | C51 |
| `cards` > Cards are reachable only through their own board > Another user's card | A68 |
| `cards` > Cards are reachable only through their own board > Another user's card under an own board | A69 |
| `cards` > Cards are reachable only through their own board > Card under the wrong own board | A70 |
| `cards` > Cards are reachable only through their own board > Create in a column of another board | A71 |
| `cards` > Cards are reachable only through their own board > Malformed card ID | A72 |
| `cards` > Cards are reachable only through their own board > Missing card and invalid body | A73 |
| `cards` > No limit on the number of cards > Many cards | A74 |
| `cards` > Card operations in the API document > Operations and tag | A75 |
| `cards` > Card operations in the API document > Error statuses | A76 |
| `cards` > Card operations in the API document > Response schemas | A77 |
| `cards` > Card operations in the API document > Request schemas | A78 |
| `boards` > A full board embeds its cards > Board with cards | A80, C08 |
| `boards` > A full board embeds its cards > Order after a move | A81 |
| `boards` > A full board embeds its cards > New board | A82 |
| `boards` > A full board embeds its cards > Renamed board | A83 |
| `boards` > A full board embeds its cards > Column responses have no cards | A84 |
| `boards` > A full board embeds its cards (one consistent snapshot) | C57 |
| `boards` > A full board embeds its cards > Card created while the board is read | C57 |
| `boards` > Board list entries carry their card count > Counts per board | A85, C29 |
| `boards` > Board list entries carry their card count > Count follows deletes | A86 |
| `boards` > Board list entries carry their card count > Moves keep the count | A87 |
| `boards` > Board schemas with cards in the API document > Column schemas | A88 |
| `boards` > Board schemas with cards in the API document > Card count | A89 |
| `boards` > Board representations > Full board body | A90 |
| `boards` > Board representations > Board without columns | A91 |
| `boards` > Board representations > List item has no columns | A92 |
| `labels` > Deleting a label removes it from cards > Label on cards of two boards | A93 |
| `labels` > Deleting a label removes it from cards > Other labels and cards stay | A94, C39 |
| `labels` > Deleting a label removes it from cards > Positions and numbers stay | A95 |
| `labels` > Deleting a label removes it from cards > Unused label | A96 |
| `labels` > Deleting a label removes it from cards > Another user's label | A97 |
| `labels` > Deleting a label removes it from cards (together or not at all) | C50 |
| `labels` > Deleting a label removes it from cards > Failure during a label delete | C50 |
| `labels` > Label edits leave cards and boards alone > Recolored label | A98 |
| `labels` > A label delete and card changes at the same time > Delete while the label is attached | A99 |
| `labels` > A label delete and card changes at the same time > Label removed while the delete waits | A105, C58 |
| `labels` > A label delete and card changes at the same time > Two labels on the same boards | A100, C56 |
| `labels` > A label delete and card changes at the same time > Board deleted at the same time | A101 |
| `labels` > A label delete waits for affected boards only for a limited time > Affected board stays locked | A102 |
| `labels` > A label delete waits for affected boards only for a limited time > Unaffected board is locked | A103 |
| `labels` > Waits for a label are bounded > Label stays locked | C46 |
| `labels` > Card updates can share a label > Label shared by two card updates | C45 |

## Acceptance tests

### A01: first card has exactly the documented body
- Source: `cards` > Card representation > New card body
- Level: E2E
- Arrange: `clock.set(2026-12-16T09:15:30.123Z)` before `signIn`, so the token is valid. New board.
- Act: create a card `Fix login` in X
- Expect: 201. The body without `id` equals the map `columnId` = X's ID, `number` 1, `title` `Fix login`, `description` `""`, `labels` `[]`, `position` 0, `createdAt` and `updatedAt` `2026-12-16T09:15:30.123Z`. `id` matches the lowercase UUID pattern.
- Must fail when: the DTO has an extra `boardId` or leaves out empty fields, so the map differs

### A02: a card shows full label objects in name order
- Source: `cards` > Card representation > Labels are full label objects in name order
- Level: E2E
- Arrange: labels `frontend`, `Bug`, `api`; one card
- Act: PATCH `labelIds` in the order frontend, Bug, api
- Expect: 200. `labels` equals the entries of `GET /api/v1/labels` as whole objects, in the order `api`, `Bug`, `frontend`.
- Must fail when: labels come back in request order, or only as IDs or short objects

### A03: a renamed label shows at its new place without touching the card
- Source: `cards` > Card representation > Renamed label
- Level: E2E
- Arrange: labels `Bug` and `frontend` on one card; advance to T1
- Act: PATCH the label `Bug` to `Zebra`, then GET the card
- Expect: `labels` names are `frontend`, `Zebra`; the card's `updatedAt` is T0
- Must fail when: the card stores a copy of the label name, or a label rename touches its cards

### A04: a new card is appended with a normalized title
- Source: `cards` > Create a card > Card appended
- Level: E2E
- Arrange: X has two cards
- Act: create with `{"title":"  Fix login "}` in X
- Expect: 201 with `title` `Fix login` and `position` 2
- Must fail when: the card is inserted at position 0, or the title is stored untrimmed

### A05: create ignores every field except title
- Source: `cards` > Create a card > Other fields in the body are ignored
- Level: E2E
- Arrange: X has the cards 1 and 2; one own label
- Act: create in X with `title`, `"description":"x"`, `"position":0`, `"number":99` and the own label in `labelIds`
- Expect: 201 with `description` `""`, `labels` `[]`, `position` 2, `number` 3
- Must fail when: the request DTO accepts any of the extra fields, or rejects unknown ones

### A06: create without a title stores nothing
- Source: `cards` > Create a card > Missing title
- Level: E2E
- Arrange: new board
- Act: create with `{}` in X
- Expect: 400 `VALIDATION_FAILED` with exactly `title` `REQUIRED`; the board is unchanged
- Must fail when: the card is saved before validation

### A07: title limit is counted in code points after trimming
- Source: `cards` > Create a card > Title at and over the limit; shared `text-length` > Length is counted in Unicode code points, Backend rejects text outside its length limits
- Level: E2E
- Arrange: new board
- Act: create with one space, 200 emoji (U+1F600) and one space; then with 201 emoji
- Expect: 201 and the 200 emoji come back; then 400 with exactly `{"field":"title","code":"TOO_LONG","max":200}`
- Must fail when: length is counted in UTF-16 units or before trimming (first create fails), or the column is too small (500)

### A08: line break in the title
- Source: `cards` > Create a card > Line break in the title
- Level: E2E
- Arrange: new board
- Act: create with the title `"a\nb"`
- Expect: 400 with exactly `title` `INVALID_CHARACTER`
- Must fail when: the title is validated as multi-line text

### A09: every card endpoint needs a token
- Source: `cards` > Create a card > No token; proposal > Shared requirements ("All five endpoints are protected")
- Level: E2E
- Arrange: a board with one card
- Act: parameterized over create, get, update, move and delete, each with a valid path and body and no token
- Expect: 401 `UNAUTHENTICATED` each; the board is unchanged
- Must fail when: one of the routes is listed in `PublicRoutes`

### A10: numbers count across the columns of a board
- Source: `cards` > Card numbers count up per board > Numbers across columns
- Level: E2E
- Arrange: new board
- Act: create a card in X, then one in Y
- Expect: numbers 1 and 2; both have position 0
- Must fail when: the number is counted per column

### A11: the number of a deleted newest card is not reused
- Source: `cards` > Card numbers count up per board > Newest card deleted
- Level: E2E
- Arrange: cards 1 to 4 in X; delete card 4
- Act: create a card in X
- Expect: `number` 5, `position` 3
- Must fail when: the number is `MAX(number) + 1` or the card count plus one

### A12: numbers of cards that went with their column are not reused
- Source: `cards` > Card numbers count up per board > Column with the newest cards deleted
- Level: E2E
- Arrange: card 1 in X, cards 2 and 3 in Y; delete column Y
- Act: create a card in X
- Expect: `number` 4
- Must fail when: deleting a column lowers or recomputes the counter

### A13: each board counts for itself
- Source: `cards` > Card numbers count up per board > Each board counts for itself
- Level: E2E
- Arrange: board 1 with three cards; new board 2 of the same user
- Act: create a card in board 2
- Expect: `number` 1
- Must fail when: one counter or sequence is shared by all boards

### A14: a rejected create uses up no number
- Source: `cards` > Card numbers count up per board > Rejected create
- Level: E2E
- Arrange: card 1 exists
- Act: create with `"title":"   "`, then with a valid title
- Expect: 400 with `title` `REQUIRED`, then 201 with `number` 2
- Must fail when: the number is taken before validation

### A15: board and column changes keep the counter
- Source: `cards` > Card numbers count up per board > Number stays after board and column changes
- Level: E2E
- Arrange: card 1 exists; rename the board, add a column
- Act: create a card
- Expect: `number` 2
- Must fail when: saving a board from a rename or column change writes the counter back as 0 (the create then fails on the unique number)

### A16: a loaded card equals its entry in the full board
- Source: `cards` > Get a card > Card loaded; `cards` > Card representation
- Level: E2E
- Arrange: a card with a description and two labels, next to a second card
- Act: GET the card and GET the board
- Expect: 200; the body equals the card's entry in `columns[X].cards`, and the same JSON as the PATCH response that set the labels
- Must fail when: the board leaves out the description or uses another card shape

### A17: no endpoint lists cards on their own
- Source: `cards` > Get a card > No card list endpoint
- Level: E2E
- Arrange: own board
- Act: GET `/api/v1/boards/{boardId}/cards` and GET `/api/v1/boards/{boardId}/columns/{columnId}/cards`
- Expect: 404 `ROUTE_NOT_FOUND` both
- Must fail when: a list endpoint exists, or `cards` is taken for a malformed ID and answers `NOT_FOUND`

### A18: a title change keeps everything else
- Source: `cards` > Update a card > Title only
- Level: E2E
- Arrange: card with a description and a label at position 1; T1
- Act: PATCH `{"title":" Fix logout "}`
- Expect: 200; the body equals the card before plus `title` `Fix logout` and `updatedAt` T1. GET returns the same.
- Must fail when: absent fields are cleared, or `createdAt` is rewritten

### A19: a description keeps inner line breaks and tabs
- Source: `cards` > Update a card > Multi-line description
- Level: E2E
- Arrange: one card
- Act: PATCH `{"description":" a\r\nb\tc "}`
- Expect: 200 with `description` `"a\nb\tc"`
- Must fail when: the description is validated as a single line, or CRLF is stored as sent

### A20: a whitespace-only description is removed, not rejected
- Source: `cards` > Update a card > Description removed
- Level: E2E
- Arrange: card with a description
- Act: PATCH `{"description":"  "}`
- Expect: 200 with `description` `""`, also on GET
- Must fail when: an empty description is `REQUIRED` or treated as "not sent"

### A21: description limit in code points
- Source: `cards` > Update a card > Description at and over the limit
- Level: E2E
- Arrange: one card
- Act: PATCH a description of 10,000 times U+1F600, then of 10,001
- Expect: 200 and GET returns the full 10,000; then 400 with exactly `{"field":"description","code":"TOO_LONG","max":10000}`, and GET still returns the 10,000
- Must fail when: UTF-16 units are counted, or the text is truncated

### A22: null fields are REQUIRED
- Source: `cards` > Update a card > Null fields
- Level: E2E
- Arrange: card with a description and a label; T1
- Act: PATCH `{"title":null,"description":null,"labelIds":null}`
- Expect: 400 with exactly `description`, `labelIds` and `title`, each `REQUIRED`; the board is unchanged
- Must fail when: `labelIds: null` counts as absent or as an empty set

### A23: one invalid field stores none of the others
- Source: `cards` > Update a card > One invalid field
- Level: E2E
- Arrange: card with a label; a second own label; T1
- Act: PATCH a valid title, the second label and a description of 10,001 letters
- Expect: 400 with exactly `description` `TOO_LONG`; the board is unchanged
- Must fail when: labels are stored before the text is validated

### A24: column, position and number in a PATCH are ignored
- Source: `cards` > Update a card > Fields that can't be changed
- Level: E2E
- Arrange: X has the cards 1 to 3
- Act: PATCH card 3 with `title` `Fix logout`, `columnId` of Y, `"position":0`, `"number":99`
- Expect: 200 with the new title, `columnId` of X, `position` 2, `number` 3; Y has no cards
- Must fail when: the update request accepts placement fields

### A25: labelIds replaces the whole set
- Source: `cards` > labelIds replaces the label set > Set replaced
- Level: E2E
- Arrange: card with `Bug` and `api`; label `frontend`
- Act: PATCH `labelIds` with `api` and `frontend`
- Expect: 200 with exactly `api`, `frontend`; GET returns the same
- Must fail when: labels are only added, so `Bug` stays

### A26: an empty labelIds removes all labels and deletes none
- Source: `cards` > labelIds replaces the label set > All labels removed
- Level: E2E
- Arrange: card with two labels
- Act: PATCH `{"labelIds":[]}`
- Expect: 200 with `labels` `[]`, also on GET; the label list still holds both
- Must fail when: an empty array counts as "not sent", or removing cascades to the label rows

### A27: one label sent twice in different letter case counts once
- Source: `cards` > labelIds replaces the label set > Duplicate IDs; D12
- Level: E2E
- Arrange: label `Bug`, one card
- Act: PATCH `labelIds` with the lowercase and the uppercase ID
- Expect: 200 with `Bug` once
- Must fail when: duplicates are rejected, or compared as strings and inserted twice (500)

### A28: one label on two boards
- Source: `cards` > labelIds replaces the label set > Same label on two boards; shared `domain-label` > Labels are shared across a user's boards
- Level: E2E
- Arrange: two boards with one card each; label `Bug`
- Act: PATCH both cards with `Bug`
- Expect: 200 twice; both cards carry `Bug` on GET
- Must fail when: attaching moves the label from the first card to the second

### A29: no limit on labels per card
- Source: `cards` > labelIds replaces the label set > Many labels; D13
- Level: E2E
- Arrange: 100 labels
- Act: PATCH a card with all 100 IDs
- Expect: 200 with 100 labels, the same IDs as sent
- Must fail when: the list has a size limit

### A30: a malformed entry is reported by its index
- Source: `cards` > Invalid entries in labelIds > Malformed entry
- Level: E2E
- Arrange: card with one label; two other own labels
- Act: PATCH `labelIds` with the two IDs and `nope`
- Expect: 400 with exactly `{"field":"labelIds[2]","code":"INVALID_FORMAT"}`; the board is unchanged
- Must fail when: the path is `labelIds`, or the valid IDs are attached anyway

### A31: a null entry is REQUIRED
- Source: `cards` > Invalid entries in labelIds > Null entry
- Level: E2E
- Arrange: card with one label
- Act: PATCH `{"labelIds":[null]}`
- Expect: 400 with exactly `labelIds[0]` `REQUIRED`; the card still has its label
- Must fail when: null entries are dropped and the set becomes empty

### A32: another user's label is not found
- Source: `cards` > Invalid entries in labelIds > Another user's label
- Level: E2E
- Arrange: user A has a label; user B has a card with their own label; T1
- Act: B sends `title` `X` and A's label ID
- Expect: 404 `NOT_FOUND`; B's board is unchanged
- Must fail when: labels are looked up without the owner (200, leaks A's label), or foreign IDs are silently skipped

### A33: a deleted label answers like a missing card
- Source: `cards` > Invalid entries in labelIds > Deleted label; D14
- Level: E2E
- Arrange: one card; a label that was deleted
- Act: PATCH the card with the deleted ID; PATCH a random card ID with `{"title":"X"}`
- Expect: both 404, and the two response bodies are equal
- Must fail when: the error names the label

### A34: an unknown label wins over field errors
- Source: `cards` > Invalid entries in labelIds > Unknown label and invalid title; design > Request flow ("the 404 wins")
- Level: E2E
- Arrange: one card
- Act: parameterized: `title` `""` with an unknown label ID; `labelIds` with `nope` followed by an unknown ID
- Expect: 404 `NOT_FOUND` both
- Must fail when: validation runs before the label lookup

### A35: move within the column
- Source: `cards` > Move a card > Move within the column
- Level: E2E
- Arrange: X has A, B, C
- Act: move A to X, position 2
- Expect: 200; the body has only the field `cards`, holding B, C, A with positions 0, 1, 2
- Must fail when: the position is taken as "insert before" (B, A, C), or the column is returned twice

### A36: move into the middle of another column
- Source: `cards` > Move a card > Move into the middle of another column; D11
- Level: E2E
- Arrange: X has A, B, C; Y has D, E
- Act: move B to Y, position 1
- Expect: `cards` is A(X,0), C(X,1), D(Y,0), B(Y,1), E(Y,2) in this order, and equals the concatenated `cards` of X and Y from the full board
- Must fail when: the target comes first, the source gap stays open, or cards are sorted by position across columns

### A37: move to the end of another column
- Source: `cards` > Move a card > Move to the end of another column; shared `api-conventions` > Move target is the final position
- Level: E2E
- Arrange: X has A; Y has three cards
- Act: move A to Y, position 3
- Expect: 200; A is the last entry with position 3
- Must fail when: the same-column range 0 to n-1 is used for another column

### A38: the only card into an empty column
- Source: `cards` > Move a card > Only card into an empty column
- Level: E2E
- Arrange: X has A; Y is empty
- Act: move A to Y, position 0
- Expect: `cards` holds exactly A with Y's `columnId` and position 0; in the full board X has `[]`
- Must fail when: an empty target is rejected, or the moved card is listed twice

### A39: a move keeps the card's identity
- Source: `cards` > Move a card > Identity is kept
- Level: E2E
- Arrange: card with a description and two labels in X; T1
- Act: move it to Y, position 0
- Expect: the card equals itself before, apart from `columnId`, `position` and `updatedAt`
- Must fail when: the move is a delete and a create, or label attachments are lost

### A40: a third column is untouched
- Source: `cards` > Move a card > Other columns are untouched
- Level: E2E
- Arrange: X, Y and Z have two cards each; T1
- Act: move a card from X to Y
- Expect: no card of Z is in the response; Z's entry in the full board is unchanged
- Must fail when: positions are shifted for the whole board

### A41: position n in the same column is out of range
- Source: `cards` > Move validation > Position equal to the count in the same column
- Level: E2E
- Arrange: X has three cards; T1
- Act: move the first to X, position 3
- Expect: 400 with exactly `{"field":"position","code":"OUT_OF_RANGE","min":0,"max":2}`; the board is unchanged
- Must fail when: the other-column range 0 to n is used

### A42: position n+1 in another column is out of range
- Source: `cards` > Move validation > Position over the count in another column
- Level: E2E
- Arrange: X has one card, Y has three; T1
- Act: move X's card to Y, position 4
- Expect: 400 with `position` `OUT_OF_RANGE`, `min` 0, `max` 3; the board is unchanged
- Must fail when: the position is clamped, or the range uses the source's count

### A43: empty target column allows only position 0
- Source: `cards` > Move validation > Empty target column
- Level: E2E
- Arrange: X has one card, Y is empty
- Act: move it to Y, position 1
- Expect: 400 with `position` `OUT_OF_RANGE`, `min` 0, `max` 0
- Must fail when: `max` is -1 or the card lands at position 1

### A44: negative and huge positions
- Source: `cards` > Move validation > Negative and huge positions
- Level: E2E
- Arrange: X has three cards
- Act: move one within X to -1, then to 99999999999999999999
- Expect: both 400 with `position` `OUT_OF_RANGE`, `min` 0, `max` 2
- Must fail when: `position` is parsed as `Int` (`MALFORMED_REQUEST`)

### A45: both move fields are required
- Source: `cards` > Move validation > Empty body object, and the requirement ("missing or `null`"); D5
- Level: E2E
- Arrange: one card
- Act: parameterized: `{}`; `{"columnId":null,"position":null}`; `{"position":0}`
- Expect: 400 with exactly `columnId` and `position` `REQUIRED`; the same; exactly `columnId` `REQUIRED`
- Must fail when: a missing `columnId` means the current column

### A46: a malformed column ID hides the range check
- Source: `cards` > Move validation > Malformed column ID in the body
- Level: E2E
- Arrange: one card
- Act: move with `{"columnId":"abc","position":-1}`
- Expect: 400 with exactly `columnId` `INVALID_FORMAT`
- Must fail when: a negative position is reported too, or the malformed ID is 404

### A47: a position of another type is malformed
- Source: `cards` > Move validation > Position of another type; shared `api-errors` > Top-level error codes
- Level: E2E
- Arrange: one card
- Act: move with a valid `columnId` and `"position":"a"`
- Expect: 400 `MALFORMED_REQUEST` with empty `fieldErrors`
- Must fail when: `position` is read as a string and validated

### A48: a target column that can't be reached is not found
- Source: `cards` > Move validation > Target column not found; shared `domain-card` > A card stays in one board
- Level: E2E
- Arrange: user A has board 1 with two cards and board 2 with a card; user B has a board; T1
- Act: parameterized over `columnId`: random, a column of board 2, a column of B's board; each with position -1
- Expect: 404 `NOT_FOUND`; all three boards are unchanged
- Must fail when: the column is looked up by owner only (board 2 accepted), or the range is checked first

### A49: deleting a middle card closes the gap
- Source: `cards` > Delete a card > Middle card deleted; `cards` > Card changes move updated times
- Level: E2E
- Arrange: X has A, B, C; T1
- Act: delete B
- Expect: 204 with an empty body; X holds A and C equal to before, with C at position 1; the board's `updatedAt` is T1; the `updatedAt` of X, Y and Z is T0
- Must fail when: the gap stays, or C gets a new `updatedAt`

### A50: deleting a card keeps its labels
- Source: `cards` > Delete a card > Labels remain
- Level: E2E
- Arrange: card with `Bug`
- Act: delete the card
- Expect: 204; the label list equals the one before
- Must fail when: deletion cascades from the attachment to the label

### A51: delete twice
- Source: `cards` > Delete a card > Delete twice
- Level: E2E
- Arrange: X has A, B; delete A
- Act: delete A again
- Expect: 404 `NOT_FOUND`; B is still there at position 0
- Must fail when: deleting a missing card answers 204

### A52: a deleted card can't be changed or read
- Source: `cards` > Delete a card > Change after delete; shared `domain-ordering` > Changes to a deleted card are not found
- Level: E2E
- Arrange: X has A, B; A was deleted; T1
- Act: parameterized over PATCH with a title, move to Y position 0, GET, each for A
- Expect: 404 `NOT_FOUND`; the board is unchanged
- Must fail when: a save recreates the row

### A53: deleting a column deletes only its cards
- Source: `cards` > Cards are deleted with their column or board > Column with cards deleted
- Level: E2E
- Arrange: X has three cards, one with a label; Y has two cards; T1
- Act: delete column X
- Expect: 204; each of the three cards is 404; Y's `cards` are unchanged; the label is still listed
- Must fail when: the column delete fails on the foreign key (500), or cards are moved to another column

### A54: deleting a board deletes its cards
- Source: `cards` > Cards are deleted with their column or board > Board with cards deleted
- Level: E2E
- Arrange: board 1 with labeled cards in two columns; board 2 with one labeled card
- Act: delete board 1
- Expect: 204; `board_service.cards` has no row with board 1's ID; board 2 is unchanged; all labels are still listed
- Must fail when: the delete fails on a foreign key, or leaves orphan rows

### A55: the same values again change nothing
- Source: `cards` > Card changes that change nothing > Same values again
- Level: E2E
- Arrange: card `Fix login` with a description and two labels; T1
- Act: PATCH `" Fix login "`, the same description and the two label IDs in reversed order
- Expect: 200 with the unchanged card; the board is unchanged
- Must fail when: values are compared before normalization, or label IDs as ordered lists

### A56: an empty patch changes nothing
- Source: `cards` > Card changes that change nothing > Empty patch
- Level: E2E
- Arrange: card with a description and a label; T1
- Act: PATCH `{}`
- Expect: 200 with the unchanged card; the board is unchanged
- Must fail when: every PATCH sets `updatedAt`, or absent `labelIds` clears the labels

### A57: a move to the current place changes nothing
- Source: `cards` > Card changes that change nothing > Move to the current place
- Level: E2E
- Arrange: X has A, B, C; T1
- Act: move B to X, position 1
- Expect: 200 with A, B, C unchanged; the board is unchanged
- Must fail when: an identity move fails, or touches the board

### A58: one differing field of several is a change
- Source: `cards` > Card changes that change nothing > One of several fields differs
- Level: E2E
- Arrange: one card; T1
- Act: PATCH the current title and a new description
- Expect: 200; the card's and the board's `updatedAt` are T1
- Must fail when: one unchanged field stops the whole update

### A59: a create moves the board's time, not the column's
- Source: `cards` > Card changes move updated times > Create
- Level: E2E
- Arrange: X has a card; T1
- Act: create a card in X
- Expect: the board's `updatedAt` equals the card's `createdAt` (T1); X's and the other card's `updatedAt` are T0
- Must fail when: the board isn't touched, or the column is touched too

### A60: a label change is a card change
- Source: `cards` > Card changes move updated times > Labels changed
- Level: E2E
- Arrange: card with `Bug`; label `api`; T1
- Act: PATCH only `labelIds` with `api`
- Expect: the card's and the board's `updatedAt` are T1; the `updatedAt` of X, Y and Z is T0
- Must fail when: only title and description count as changes

### A61: a move within the column touches only the board
- Source: `cards` > Card changes move updated times > Move within the column
- Level: E2E
- Arrange: X has A, B, C; T1
- Act: move C to X, position 0
- Expect: the board's `updatedAt` is T1; all three cards have T0; the `updatedAt` of X, Y and Z is T0
- Must fail when: the moved card gets T1, as columns do

### A62: a move to another column touches the moved card and the board
- Source: `cards` > Card changes move updated times > Move to another column
- Level: E2E
- Arrange: X has A, B, C; Y has D, E; T1
- Act: move B to Y, position 0
- Expect: B and the board have T1; A, C, D, E and the columns X, Y, Z have T0
- Must fail when: shifted cards or the columns get T1

### A63: a card delete moves its board to the front of the list
- Source: `cards` > Card changes move updated times > Card change reorders the board list
- Level: E2E
- Arrange: board A with a card; one minute later board B; T1
- Act: delete A's card, list the boards
- Expect: A before B
- Must fail when: a card delete doesn't touch the board

### A64: ten simultaneous creates
- Source: `cards` > Card writes on one board run one after the other > Simultaneous creates
- Level: E2E
- Arrange: new board
- Act: ten creates released from one barrier, five in X and five in Y
- Expect: ten times 201; the numbers are 1 to 10, each once; X and Y have the positions 0 to 4, each once
- Must fail when: the number or position is read before the board lock (500 on the unique number, or duplicate positions)

### A65: opposite moves at the same time
- Source: `cards` > Card writes on one board run one after the other > Opposite moves at the same time
- Level: E2E, 10 repetitions
- Arrange: X and Y have three cards each
- Act: released from one barrier: move a card of X to Y position 0, and a card of Y to X position 0
- Expect: both 200; X and Y have three cards each, positions 0, 1, 2; all six cards exist once and the two moved ones changed columns
- Must fail when: moves lock the two columns in different order (deadlock, 500) or don't lock

### A66: move against a delete of the target column
- Source: `cards` > Card writes on one board run one after the other > Move and column delete at the same time
- Level: E2E
- Arrange: X has A, B, C; hold the board's lock
- Act: line up a move of B to Y position 0 and a delete of column Y; parameterized over which is sent first; release
- Expect: the delete is 204. Either the move is 200, B is 404 and X holds A, C at 0, 1; or the move is 404 `NOT_FOUND` and X holds A, B, C at 0, 1, 2.
- Must fail when: the target column isn't looked up again under the lock (500 on the foreign key when the delete is first)

### A67: simultaneous changes of different fields are both kept
- Source: `cards` > Card writes on one board run one after the other > Update of different fields at the same time
- Level: E2E
- Arrange: one card; hold the board's lock
- Act: line up a PATCH of the title and a PATCH of the description; release
- Expect: both 200; GET shows the new title and the new description
- Must fail when: the card is read before the lock and written back whole, which loses one change

### A68: another user's card is not found
- Source: `cards` > Cards are reachable only through their own board > Another user's card
- Level: E2E
- Arrange: user A has a board with two cards; T1
- Act: user B sends GET, PATCH `{"title":"X"}`, move and DELETE for A's board and card IDs, and the same for random IDs
- Expect: 404 each; for each method both bodies are equal; A's board is unchanged
- Must fail when: the owner isn't checked on one of the four endpoints

### A69: another user's card under an own board
- Source: `cards` > Cards are reachable only through their own board > Another user's card under an own board
- Level: E2E
- Arrange: A's board has a card; B has a board with a card; T1
- Act: B sends GET, PATCH, move (to an own column) and DELETE for A's card ID under B's board
- Expect: 404 `NOT_FOUND` each; both boards are unchanged
- Must fail when: the card is loaded by ID alone after the board check

### A70: a card under the wrong own board
- Source: `cards` > Cards are reachable only through their own board > Card under the wrong own board
- Level: E2E
- Arrange: one user with two boards and a card in the first; T1
- Act: GET, PATCH, move (to a column of the second board) and DELETE for the card under the second board
- Expect: 404 `NOT_FOUND` each; both boards are unchanged
- Must fail when: the card is checked against the owner and not against the board

### A71: create in a column that isn't in the board
- Source: `cards` > Cards are reachable only through their own board > Create in a column of another board
- Level: E2E
- Arrange: one user with two boards; another user with a board
- Act: create under the second board for a column of the first; create under the second board for the other user's column; create under the other user's board and column
- Expect: 404 `NOT_FOUND` each; `board_service.cards` is empty
- Must fail when: only the column's existence is checked

### A72: a malformed card ID is not found
- Source: `cards` > Cards are reachable only through their own board > Malformed card ID; shared `api-conventions` > Malformed path identifiers are not found
- Level: E2E
- Arrange: own board
- Act: GET `/api/v1/boards/{boardId}/cards/abc`
- Expect: 404 `NOT_FOUND` (not `ROUTE_NOT_FOUND`)
- Must fail when: the conversion failure answers 400

### A73: a missing reference wins over an invalid body
- Source: `cards` > Cards are reachable only through their own board > Missing card and invalid body, and the requirement ("reported before field validation")
- Level: E2E
- Arrange: own board with a card
- Act: parameterized: PATCH `{"title":""}` for a random card; move `{}` for a random card; create `{}` in a random column
- Expect: 404 `NOT_FOUND` each
- Must fail when: the body is validated with `@Valid` before the lookup

### A74: no limit on cards
- Source: `cards` > No limit on the number of cards > Many cards
- Level: E2E
- Arrange: 500 cards in X
- Act: create one more and load the board
- Expect: 201 with `position` 500; X holds 501 cards with the positions 0 to 500 in order
- Must fail when: there is a cap, or cards are loaded page by page

### A75: card operations in the document
- Source: `cards` > Card operations in the API document > Operations and tag
- Level: E2E (`OpenApiSnapshotTest`, on the generated document)
- Arrange: the generated document
- Act: read the paths of D1
- Expect: `POST .../columns/{columnId}/cards` is `createCard`; `GET`, `PATCH`, `DELETE .../cards/{cardId}` are `getCard`, `updateCard`, `deleteCard`; `POST .../cards/{cardId}/move` is `moveCard`. These paths have no other methods, and every `tags` is `["Cards"]`.
- Must fail when: an operation ID is generated from the method name, or a tag is missing

### A76: card operations document their statuses and codes
- Source: `cards` > Card operations in the API document > Error statuses, and the requirement (400 codes)
- Level: E2E (`OpenApiSnapshotTest`)
- Arrange: the generated document
- Act: read the responses of the five operations
- Expect: exactly the statuses of the scenario; 404 names `NOT_FOUND`; 400 of create, update and move names `VALIDATION_FAILED` and `MALFORMED_REQUEST`
- Must fail when: an `@ApiErrors` is missing, or create documents 200

### A77: card response schemas
- Source: `cards` > Card operations in the API document > Response schemas
- Level: E2E (`OpenApiSnapshotTest`)
- Arrange: the generated document
- Act: follow the response schemas of `createCard`, `getCard`, `updateCard` and `moveCard`
- Expect: the first three use one card schema with exactly the nine fields, all required, none nullable; `id` and `columnId` have the format `uuid`; `number` and `position` are `integer`/`int32`; `labels` items reference the schema `createLabel` returns. The move schema has only the required `cards`, whose items are the card schema.
- Must fail when: `number` is an `int64`, or labels get a schema of their own

### A78: card request schemas
- Source: `cards` > Card operations in the API document > Request schemas
- Level: E2E (`OpenApiSnapshotTest`)
- Arrange: the generated document
- Act: follow the request schemas of create, update and move
- Expect: as the scenario states, including `labelIds` items of type `string` and format `uuid`; no property and no array item has `nullable: true`
- Must fail when: the items of `labelIds` stay nullable, or `position` is documented as a string

### A79: uppercase IDs are accepted everywhere
- Source: shared `api-conventions` > UUIDs are lowercase canonical strings
- Level: E2E
- Arrange: X has a card
- Act: move it with the board and card ID in the path and the `columnId` of Y in the body, all in uppercase
- Expect: 200; `id` and `columnId` in the response are lowercase, and the card is in Y
- Must fail when: the body's `columnId` is compared as a string

### A80: the full board embeds its cards
- Source: `boards` > A full board embeds its cards > Board with cards
- Level: E2E
- Arrange: A and B in `To do`; C in `Done` with a description and a label
- Act: GET the board
- Expect: `To do` has A, B; `In progress` has `[]`; `Done` has C, equal to the body of `getCard` for C
- Must fail when: cards without a label are lost by an inner join, or an empty column has no `cards`

### A81: the full board shows the order after a move
- Source: `boards` > A full board embeds its cards > Order after a move
- Level: E2E
- Arrange: `To do` has A, B
- Act: move B to position 0, then GET the board
- Expect: B, A with the positions 0, 1
- Must fail when: cards are sorted by number or creation

### A82: a new board has empty card lists
- Source: `boards` > A full board embeds its cards > New board
- Level: E2E
- Arrange: signed-in user
- Act: create a board
- Expect: each of the three columns in the 201 body has `cards` equal to `[]`
- Must fail when: the create response still uses the column shape without cards

### A83: renaming a board returns its cards
- Source: `boards` > A full board embeds its cards > Renamed board
- Level: E2E
- Arrange: board with cards in two columns, one with a label; T1
- Act: PATCH the board's name
- Expect: 200; `columns` equals the one before
- Must fail when: the rename response has empty card lists

### A84: column endpoints return no cards
- Source: `boards` > A full board embeds its cards > Column responses have no cards; D8
- Level: E2E
- Arrange: board with cards in every column
- Act: create a column, rename a column, move a column
- Expect: every returned column has exactly `id`, `name`, `position`, `createdAt`, `updatedAt`
- Must fail when: `cards` is added to the shared column DTO

### A85: the board list carries counts
- Source: `boards` > Board list entries carry their card count > Counts per board
- Level: E2E
- Arrange: board 1 with two cards in X and one in Y; board 2 without cards
- Act: list the boards
- Expect: `cardCount` 3 and 0
- Must fail when: only the first column is counted, or a board without cards is missing

### A86: the count follows card and column deletes
- Source: `boards` > Board list entries carry their card count > Count follows deletes
- Level: E2E
- Arrange: X has three cards, Y has two
- Act: delete a card of X, list; delete column Y, list
- Expect: `cardCount` 4, then 2
- Must fail when: the count is the highest number ever assigned, or a stored counter that column deletes miss

### A87: a move keeps the count
- Source: `boards` > Board list entries carry their card count > Moves keep the count
- Level: E2E
- Arrange: X has two cards, Y has one
- Act: move a card from X to Y, list
- Expect: `cardCount` 3
- Must fail when: the moved card is counted twice

### A88: full-board columns have their own schema
- Source: `boards` > Board schemas with cards in the API document > Column schemas
- Level: E2E (`OpenApiSnapshotTest`)
- Arrange: the generated document
- Act: follow the items of the full board's `columns`, and the response schema of `createColumn`
- Expect: the first has exactly `id`, `name`, `position`, `createdAt`, `updatedAt`, `cards`, all required and none nullable, and its `cards` items are the schema `getCard` returns; the second has no `cards`
- Must fail when: both share one schema

### A89: the list item schema has the count
- Source: `boards` > Board schemas with cards in the API document > Card count
- Level: E2E (`OpenApiSnapshotTest`)
- Arrange: the generated document
- Act: read the list item schema and the full board schema
- Expect: `cardCount` is required and an `integer` in the first and absent in the second
- Must fail when: the count is nullable or also on the full board

### A90: full board fields stay as they are
- Source: `boards` > Board representations > Full board body
- Level: E2E (existing test `BoardE2eTest`, kept, with a card added)
- Arrange: board `Roadmap`/`CRD` created at `2026-11-15T09:15:30.123Z`
- Act: GET the board
- Expect: exactly `id`, `name`, `key`, `createdAt`, `updatedAt`, `columns` with the scenario's values. After a card was added, the key set is still the same.
- Must fail when: `cardCount`, `lastCardNumber` or a top-level `cards` appears on the full board

### A91: board without columns
- Source: `boards` > Board representations > Board without columns
- Level: E2E (existing test, with a card added to one column)
- Arrange: board whose columns were all deleted, one of them with a card
- Act: GET the board
- Expect: `columns` is `[]`
- Must fail when: columns are built from the cards that are left

### A92: list item fields
- Source: `boards` > Board representations > List item has no columns
- Level: E2E (rewrite of the existing list item test)
- Arrange: one new board
- Act: list the boards
- Expect: the entry equals the created board without `columns`, plus `cardCount` 0
- Must fail when: `cardCount` is missing or the entry carries cards

### A93: deleting a label on two boards
- Source: `labels` > Deleting a label removes it from cards > Label on cards of two boards; D9
- Level: E2E
- Arrange: `Bug` on two cards of board X and one of Y; board Z has cards without it, one with another label; T1
- Act: delete `Bug`
- Expect: 204; the three cards exist without `Bug` and have `updatedAt` T1, as do the boards X and Y; every other field of X and Y is as before; Z is unchanged
- Must fail when: only the first board is touched, or all of the user's boards are

### A94: other labels and cards stay
- Source: `labels` > Deleting a label removes it from cards > Other labels and cards stay
- Level: E2E
- Arrange: card 1 with `Bug` and `api`, card 2 of the same board with `api`; T1
- Act: delete `Bug`
- Expect: card 1 carries exactly `api` and has T1; card 2 is unchanged (T0)
- Must fail when: all labels of an affected card are cleared, or all cards of the board are touched

### A95: positions and numbers stay
- Source: `labels` > Deleting a label removes it from cards > Positions and numbers stay
- Level: E2E
- Arrange: X has cards 1 to 3, two with `Bug`
- Act: delete `Bug`, then create a card in X
- Expect: cards 1 to 3 keep `position` and `number`; the new card has number 4 and position 3
- Must fail when: touching the board resets the counter

### A96: deleting an unused label touches no board
- Source: `labels` > Deleting a label removes it from cards > Unused label
- Level: E2E
- Arrange: board with a card that has another label; an unused label; T1
- Act: delete the unused label
- Expect: 204; the board is unchanged; the label is gone from the list
- Must fail when: every board is touched

### A97: deleting another user's label changes nothing
- Source: `labels` > Deleting a label removes it from cards > Another user's label
- Level: E2E
- Arrange: user A's card carries A's label; T1
- Act: user B deletes the label
- Expect: 404 `NOT_FOUND`; A's board is unchanged and the card still carries the label
- Must fail when: the label is detached before the ownership check

### A98: a recolor shows on the card and moves no time
- Source: `labels` > Label edits leave cards and boards alone > Recolored label; shared `domain-board` > Board timestamps
- Level: E2E
- Arrange: card with a `RED` label; T1
- Act: PATCH the label to `BLUE`, GET the board
- Expect: the card's label has the color `BLUE`; the card's and the board's `updatedAt` are T0
- Must fail when: a label update touches the cards and boards that carry it

### A99: label delete against attaching it
- Source: `labels` > A label delete and card changes at the same time > Delete while the label is attached; design > Locks
- Level: E2E, both orders
- Arrange: a card without labels, a label; T1. Order 1: hold the row lock of the card (`SELECT ... FOR UPDATE` on `board_service.cards`), so the update stops after it has the label and board locks and its time; line up the update first, then the delete. Order 2: hold the label's row lock and line up the delete first, then the update.
- Act: in order 1, move the clock to T2 (one more minute) while both wait; then release the lock
- Expect: the delete is 204 and no card carries the label. Order 1: the update is 200, and the card's and the board's `updatedAt` are T2, the time of the delete. Order 2: the update is 404 `NOT_FOUND` and the board is unchanged. Neither request is 500.
- Must fail when: the update doesn't lock the label (500 on the foreign key in order 2), or the delete reads the affected boards before it has the label lock (card loses the label without a new time)

### A100: two labels on the same boards are deleted at once
- Source: `labels` > A label delete and card changes at the same time > Two labels on the same boards
- Level: E2E, 10 repetitions
- Arrange: two boards with one card each; label 1 attached to board X first and then Y, label 2 to Y first and then X
- Act: delete both labels, released from one barrier
- Expect: both 204; no card carries a label
- Must fail when: boards are locked in no fixed order (deadlock, 500)

### A101: label delete against a board delete
- Source: `labels` > A label delete and card changes at the same time > Board deleted at the same time
- Level: E2E, both orders
- Arrange: a board with a card that carries the label; hold the board's lock
- Act: line up the board delete and the label delete, parameterized over which is sent first; release
- Expect: both 204; the board and the label are gone
- Must fail when: an affected board that is gone by the time it is locked makes the label delete fail (404 or 500)

### A102: a label delete gives up at the lock timeout
- Source: `labels` > A label delete waits for affected boards only for a limited time > Affected board stays locked; D14
- Level: E2E, parameterized over which of the two boards is locked
- Arrange: the label is on a card of X and a card of Y; T1; hold the row lock of one board until the response is there
- Act: delete the label
- Expect: 500 `INTERNAL_ERROR`. After the release, the label is still listed and both boards are unchanged.
- Must fail when: the wait has no limit (the test's own limit of 20 seconds ends it), the locked board is skipped, or the other board was already changed

### A103: a label delete doesn't wait for other boards
- Source: `labels` > A label delete waits for affected boards only for a limited time > Unaffected board is locked
- Level: E2E
- Arrange: the label is on a card of X; hold the row lock of board Y of the same user
- Act: delete the label
- Expect: 204 while the lock on Y is still held
- Must fail when: all boards of the owner are locked

### A104: labelIds of another type is malformed
- Source: shared `api-errors` > Top-level error codes ("Wrong field type")
- Level: E2E
- Arrange: card with a label
- Act: PATCH `{"labelIds":"<id of an own label>"}`
- Expect: 400 `MALFORMED_REQUEST` with empty `fieldErrors`; the card is unchanged
- Must fail when: a single value is accepted as a list

### A105: a board that lost the label before the delete got its lock keeps its time
- Source: `labels` > A label delete and card changes at the same time > Label removed while the delete waits; D15
- Level: E2E
- Arrange: a board whose only card with `Bug` carries just that label; label `api`; clock at T1. Hold the row lock of the card (`SELECT ... FOR UPDATE` on `board_service.cards`), so the card change stops after it has the board lock and its time.
- Act: line up a PATCH of the card with `labelIds` `[api]` and then the delete of `Bug`. While both wait, move the clock to T2 (one more minute), then release.
- Expect: the PATCH is 200 and the delete 204. The card carries exactly `api`; the card's and the board's `updatedAt` are T1; `Bug` is gone from the label list.
- Must fail when: the delete touches every board it locked, so the board has T2

## Component tests

Unit tests build the services with fakes as `CardService(boards, columns, cards, labels, clock)`, `BoardService(boards, columns, clock, cards)` and `LabelService(labels, clock, boards, cards)`.

### C01: card number and position have a lower limit
- Source: design > Public surface (`Card` init)
- Level: unit
- Unit under test: `Card`
- Technique: boundary
- Arrange: -
- Act: build a `Card` with the numbers 1, 0, -1 and the positions 0, -1
- Expect: number 1 and position 0 work; the others throw `IllegalArgumentException`
- Must fail when: a check is missing or uses `> 1` or `> 0`

### C02: a card holds a label once
- Source: design > Public surface (`Card` init)
- Level: unit
- Unit under test: `Card`
- Technique: equivalence class
- Arrange: two `Label` copies with one ID and different names; two labels with different IDs and one color
- Act: build a `Card` with each pair
- Expect: the first throws `IllegalArgumentException`, the second works
- Must fail when: whole labels are compared instead of their IDs

### C03: the counter of a board can't be negative
- Source: design > Public surface (`Board`)
- Level: unit
- Unit under test: `Board`
- Technique: boundary
- Arrange: -
- Act: build a `Board` without `lastCardNumber`, with 0 and with -1
- Expect: the default is 0; 0 works; -1 throws `IllegalArgumentException`
- Must fail when: the default is 1 or the check is missing

### C04: wellFormedLabelIds skips what can't be looked up
- Source: design > Public surface, Request flow; `cards` > Invalid entries in labelIds
- Level: unit
- Unit under test: `UpdateCardRequest.wellFormedLabelIds()`
- Technique: equivalence class
- Arrange: `labelIds` with a valid ID, the same ID in uppercase, `null`, `nope`, `""` and the short form `1-1-1-1-1`; a request without `labelIds`
- Act: call it on both
- Expect: a set with the one ID; an empty set
- Must fail when: `UUID.fromString` accepts the short form, so the request becomes 404 instead of `INVALID_FORMAT`, or a null entry throws

### C05: label order by folded name in code points
- Source: design > Public surface (`sortedByName`); shared `api-conventions` > Label list order
- Level: unit
- Unit under test: `List<Label>.sortedByName()`
- Technique: break vector: case folding, non-ASCII, supplementary characters
- Arrange: labels `😀`, `ｚ` (U+FF5A), `Äpfel`, `Zebra`, `apple`
- Act: sort
- Expect: `apple`, `Zebra`, `Äpfel`, `ｚ`, `😀`
- Must fail when: names are compared as UTF-16 strings (`😀` before `ｚ`), by locale or case-sensitively

### C06: card DTO sorts the labels itself
- Source: design > Public surface ("`Card.toCardDto()` is the one place that sorts them")
- Level: unit
- Unit under test: `Card.toCardDto()`
- Technique: equivalence class
- Arrange: a card with different values in every field and the labels `frontend`, `Bug`, `api` in this order
- Act: map it
- Expect: every field equals the card's; `labels` are the `LabelDto`s of `api`, `Bug`, `frontend`
- Must fail when: `createdAt` and `updatedAt` are swapped, or the mapper trusts the given order

### C07: card list keeps the given order
- Source: design > Public surface (`toCardListDto`); D11
- Level: unit
- Unit under test: `List<Card>.toCardListDto()`
- Technique: ordering
- Arrange: cards of two columns with the positions 0, 1, 0, 1
- Act: map the list
- Expect: the same order
- Must fail when: the mapper sorts by position, which mixes the columns

### C08: full-board columns from unsorted input
- Source: design > Public surface (`toBoardColumnDtos`)
- Level: unit
- Unit under test: `BoardWithColumns.toBoardColumnDtos()`
- Technique: ordering, empty case
- Arrange: three columns and the cards of two of them, both lists shuffled
- Act: map
- Expect: columns by position; each with its own cards by position; the third has an empty list
- Must fail when: the mapper relies on the repository order, or leaves out columns without cards

### C09: title is normalized by the mapper
- Source: design > Public surface (`toCardTitle`); shared `text-length` > Text is normalized before validation
- Level: unit
- Unit under test: `CreateCardRequest.toCardTitle()`
- Technique: break vector: combining marks, Unicode spaces
- Arrange: title of U+3000, `Cafe` + U+0301, U+00A0
- Act: map
- Expect: `Café` with the composed U+00E9, without the spaces
- Must fail when: only `trim()` for ASCII spaces is used, or NFC is missing

### C10: card changes tell "not sent" from "empty"
- Source: design > Public surface (`CardChanges`, `toCardChanges`); D2, D12
- Level: unit
- Unit under test: `UpdateCardRequest.toCardChanges()`
- Technique: decision table
- Arrange: (a) nothing set; (b) description `" \n "`, `labelIds` `[]`; (c) title `" Café "`, description `"a\r\nb\rc"`, one ID in lower and upper case
- Act: map each
- Expect: (a) all null; (b) title null, description `""`, `labelIds` the empty set; (c) `Café`, `"a\nb\nc"`, a set of one ID
- Must fail when: an empty set or text is mapped to null, or a lone CR is kept

### C11: wellFormedColumnId
- Source: design > Public surface, Request flow
- Level: unit
- Unit under test: `MoveCardRequest.wellFormedColumnId()`
- Technique: equivalence class
- Arrange: `null`, `abc`, the short form `1-1-1-1-1`, a valid ID in uppercase
- Act: call it
- Expect: null, null, null, the UUID
- Must fail when: it throws before validation could report the field

### C12: text rules of a card update
- Source: `cards` > Update a card; shared `text-length` > Invalid characters are rejected, Backend rejects text outside its length limits; shared `domain-card` > Card title
- Level: unit
- Unit under test: `UpdateCardRequest` through `plainRequestValidator`
- Technique: decision table
- Arrange: title `"   "`; title with a tab; description with U+0000; description with a lone surrogate; description of 10,000 letters between two spaces
- Act: validate each
- Expect: `title` `REQUIRED`; `title` `INVALID_CHARACTER`; `description` `INVALID_CHARACTER` twice; no error
- Must fail when: the update title has no minimum, or multi-line text allows every control character

### C13: move request reports both broken fields
- Source: `cards` > Move validation; shared `api-errors` > Validation errors report all broken fields
- Level: unit
- Unit under test: `MoveCardRequest` through `plainRequestValidator`
- Technique: decision table
- Arrange: `columnId` `abc` with `position` null; `columnId` valid with `position` -1
- Act: validate each
- Expect: exactly `columnId` `INVALID_FORMAT` and `position` `REQUIRED`; no error, because the range is the service's job
- Must fail when: validation stops at the first field, or the DTO has a range of its own

### C14: several broken entries in labelIds
- Source: `cards` > Invalid entries in labelIds; shared `api-errors` > Field errors identify the field and rule
- Level: unit
- Unit under test: `UpdateCardRequest` through `plainRequestValidator`
- Technique: collection mix
- Arrange: `labelIds` `["nope", null, "<valid>", "1-1-1-1-1"]`
- Act: validate
- Expect: exactly `labelIds[0]` `INVALID_FORMAT`, `labelIds[1]` `REQUIRED`, `labelIds[3]` `INVALID_FORMAT`
- Must fail when: only the first broken entry is reported, or the short form passes

### C15: @Required on list entries
- Source: design > Changes to `:common`
- Level: unit (`:common`, next to `FieldErrorsTest`)
- Unit under test: `@Required` with a type target, through `fieldErrorsOf`
- Technique: equivalence class
- Arrange: a test request with `tags: List<@Required @ValidUuid String?>?` set to null, to `[]`, and to a valid ID followed by null
- Act: validate each
- Expect: no error; no error; exactly `tags[1]` `REQUIRED`
- Must fail when: the annotation is accepted on the entry but never evaluated, or it also makes the list itself required

### C17: create uses the locked board's state
- Source: design > Card operations (Create), Public surface (errors)
- Level: unit
- Unit under test: `CardService.create`
- Technique: state transition
- Arrange: a column with two cards, a second column with one, `lastCardNumber` 3; advance the clock
- Act: create `Fix login` in the first column
- Expect: the returned card equals the stored one: new ID, the board's and column's ID, number 4, position 2, empty description, no labels, both times now. The stored board has `lastCardNumber` 4, `updatedAt` now, and otherwise its old values. No other card changed.
- Must fail when: the position is counted per board, or the raised counter isn't saved

### C18: the counter decides, not the existing cards
- Source: design > Numbering; `cards` > Card numbers count up per board
- Level: unit
- Unit under test: `CardService.create`
- Technique: equivalence class
- Arrange: a board without cards and with `lastCardNumber` 109
- Act: create two cards
- Expect: the numbers 110 and 111
- Must fail when: the number comes from the existing cards (1)

### C19: no other write changes the counter
- Source: design > Numbering ("All other board writes copy the locked board, so they keep it"); `cards` > Card numbers count up per board
- Level: unit
- Unit under test: `BoardService.rename`, `ColumnService.create/rename/move/delete`, `CardService.update/move/delete`, `LabelService.delete`
- Technique: decision table
- Arrange: a board with `lastCardNumber` 7, two columns, two cards, a label on one
- Act: parameterized over the nine operations, each with an effective change
- Expect: the stored board has the new `updatedAt` and still `lastCardNumber` 7
- Must fail when: one of them builds the `Board` anew with the default 0, or deleting a card lowers the counter

### C20: every move within a column
- Source: design > Card operations (Move, same column); shared `domain-ordering` > Cards have dense positions in their column
- Level: unit
- Unit under test: `CardService.move`
- Technique: boundary, exhaustive over 4 cards
- Arrange: a column with A, B, C, D; a second column with two cards
- Act: parameterized over all 16 pairs of current and new position
- Expect: the result equals a list with the card removed and inserted at the new index, with positions 0 to 3; every card keeps its `updatedAt`; the second column is unchanged
- Must fail when: the shift direction or range is off by one for one pair

### C21: every move between two columns
- Source: design > Card operations (Move, other column); D11
- Level: unit
- Unit under test: `CardService.move`
- Technique: boundary, exhaustive over 3 source and 3 target cards
- Arrange: source A, B, C; target D, E, F; a third column with cards; advance the clock
- Act: parameterized over 3 source positions and the target positions 0 to 3
- Expect: the returned list is the source's remaining cards with positions 0, 1, followed by the target with the card at the new index and positions 0 to 3; only the moved card's `updatedAt` is now; the third column is unchanged
- Must fail when: the target is shifted from `position + 1`, or the source gap is closed from the wrong position

### C22: positions that would wrap to a valid Int
- Source: `cards` > Move validation; shared `api-conventions` > Move target is the final position ("of any size")
- Level: unit
- Unit under test: `CardService.move`
- Technique: break vector: numeric overflow
- Arrange: two columns with two cards each
- Act: move to 4294967296 (2^32) and to 2^64, in the same and in the other column
- Expect: `FieldOutOfRangeException` for `position` with min 0 and max 1 in the same column, max 2 in the other; no card or board changed
- Must fail when: the position is converted to `Int` before the check

### C23: a change that changes nothing writes nothing
- Source: design > Card operations ("return the stored card without a write"); D13
- Level: unit
- Unit under test: `CardService.update`, `CardService.move`
- Technique: equivalence class
- Arrange: a card with a title, a description and two labels; note `saveCount` of the card and board fakes; advance the clock
- Act: parameterized: empty `CardChanges`; all three values as stored; only the stored label set; only an empty label set on a card without labels; a move to the current column and position
- Expect: the stored card, or the column's cards, come back equal; both save counts are unchanged
- Must fail when: the row is written again with old values

### C24: each single field counts as a change
- Source: design > Card operations (Update); shared `domain-card` > Card timestamps
- Level: unit
- Unit under test: `CardService.update`
- Technique: decision table
- Arrange: a card `fix login` with a description and the label `Bug`; advance the clock
- Act: parameterized: title `Fix login` (only the letter case differs); description only; `labelIds` with one more; with none; with one swapped for another
- Expect: only that field differs in the stored card; the card's and the board's `updatedAt` are now
- Must fail when: label sets are compared by size, or titles ignoring case

### C25: one missing label rejects the whole set
- Source: design > Card operations (Update), Public surface (`requireLabels`, errors); D14
- Level: unit
- Unit under test: `CardService.requireLabels` and `CardService.update`
- Technique: collection mix
- Arrange: two own labels, one of another owner, one random ID
- Act: both functions with: both own; an own and the random ID; an own and the foreign label; the empty set
- Expect: the first and the last pass; the others throw `LabelNotFoundException`, and the card and board are unchanged
- Must fail when: it is enough that one of the labels is found

### C26: every missing reference has its exception
- Source: design > Public surface (errors)
- Level: unit
- Unit under test: `CardService.get/create/update/move/delete`
- Technique: decision table
- Arrange: the owner's boards 1 and 2 with cards; another owner's board
- Act: each function with another owner; with an unknown board; with a card or column of board 2 under board 1; `move` with a target column of board 2
- Expect: `BoardNotFoundException` for the first two; `CardNotFoundException` for the card; `ColumnNotFoundException` for the column; nothing is saved
- Must fail when: the column or card is reported for a board the user doesn't own

### C27: deleting at each place of the column
- Source: design > Card operations (Delete); shared `domain-ordering` > Cards have dense positions in their column
- Level: unit
- Unit under test: `CardService.delete`
- Technique: boundary
- Arrange: a column with three cards and another with three; advance the clock
- Act: parameterized: delete position 0, 1, 2
- Expect: the others keep their order at positions 0 and 1 and their `updatedAt`; the other column is unchanged; the board's `updatedAt` is now
- Must fail when: the gap is closed for the whole board, or not for position 0

### C28: one time per request
- Source: design > Card operations ("reads `clock.instant()` once … and uses that value everywhere"); `labels` > Deleting a label removes it from cards ("one and the same time")
- Level: unit
- Unit under test: `CardService.create/update/move/delete`, `LabelService.delete`
- Technique: break vector: time
- Arrange: a clock for tests that moves one millisecond forward on every `instant()` call; a label on two cards of one board and on one card of another
- Act: parameterized over create, label update, move to another column, card delete, label delete
- Expect: within each operation all new times are equal: the card's `createdAt` and `updatedAt`, all detached cards and all touched boards
- Must fail when: the clock is read once per saved object

### C29: board summaries
- Source: design > Public surface (`listSummaries`, `countByBoardIds`); `boards` > Board list entries carry their card count
- Level: unit
- Unit under test: `BoardService.listSummaries`
- Technique: zero, one, many
- Arrange: the owner's boards with 0, 1 and 3 cards and different `updatedAt`; another owner's board with cards; a third owner without boards
- Act: list for the first and the third owner
- Expect: newest change first, each with its count (0 for the board that is missing from the count map); an empty list for the third
- Must fail when: a board without cards is dropped, or the count query's order is used

### C30: a saved card reads back equal
- Source: design > Data model, Loading cards
- Level: persistence
- Unit under test: `JpaCardRepository.save`, `findByIdAndBoardId`
- Technique: boundary
- Arrange: a board, a column, two labels; a card with a title of 200 and a description of 10,000 supplementary characters, both labels, number 1,000,000,000 and different created and updated times; a card without labels and with an empty description
- Act: save both, flush and clear, read them
- Expect: both equal the saved cards (labels in any order); reading with another board's ID returns null
- Must fail when: the text columns count bytes or UTF-16 units, or the empty description is read as null

### C31: cards of a board and a column come with their own labels
- Source: design > Public surface (`findAllByBoardId`, `findAllByColumnId`), Loading cards
- Level: persistence
- Unit under test: `JpaCardRepository.findAllByBoardId`, `findAllByColumnId`
- Technique: zero, one, many; ordering
- Arrange: two columns with three cards each, inserted in mixed position order, with 0, 1 and 2 labels, one label shared by two cards; a second board with a labeled card
- Act: both queries
- Expect: exactly the cards of the board or column, by position within a column, each with exactly its labels; an empty column gives an empty list
- Must fail when: the label join multiplies cards, or the cards come in insert order

### C32: loading cards takes two queries
- Source: design > Goals ("One query per entity type when loading a board, regardless of how many cards it has"), Loading cards
- Level: persistence
- Unit under test: `JpaCardRepository.findAllByBoardId`
- Technique: break vector: N+1
- Arrange: Hibernate statistics enabled; a board with 2 labeled cards, then with 20, each card with 3 labels; flushed and cleared
- Act: load the cards and touch all labels
- Expect: the prepared statement count is 2 both times
- Must fail when: labels are loaded per card or per label

### C33: card counts
- Source: design > Public surface (`countByColumnId`, `countByBoardIds`)
- Level: persistence
- Unit under test: `JpaCardRepository.countByColumnId`, `countByBoardIds`
- Technique: zero, one, many
- Arrange: board 1 with two cards in one column and one in another, board 2 without cards, board 3 with a card
- Act: count each column; count the boards 1 and 2; count an empty collection
- Expect: 2, 1 and 0; a map with only board 1 to 3; an empty map
- Must fail when: boards that weren't asked for appear, or an empty collection fails in SQL

### C34: saving a stored card again
- Source: design > Data model ("never updated"), Public surface (`save`)
- Level: persistence
- Unit under test: `JpaCardRepository.save`
- Technique: state transition
- Arrange: a stored card with the labels 1 and 2
- Act: save a copy with the labels 2 and 3 and another title, description, column, position and `updatedAt`, and also another `number`; flush and clear
- Expect: the changed fields and exactly the labels 2 and 3 are stored; `number` and `created_at` are as first stored; another card that carries label 1 still has it
- Must fail when: removed labels stay, the kept label is inserted twice, or `number` is updatable

### C35: shift changes exactly the closed range
- Source: design > Public surface (`shiftPositions`)
- Level: persistence
- Unit under test: `JpaCardRepository.shiftPositions`
- Technique: boundary
- Arrange: a column with the positions 0 to 4, another column of the same board with the same positions; the cards have an old `updatedAt`
- Act: shift 1 to 3 by +1; in a second test by -1
- Expect: exactly the cards that were at 1, 2 and 3 moved by one; 0, 4 and the other column are unchanged; no `updated_at` changed
- Must fail when: a limit is exclusive, or the query filters by board

### C36: closing a gap
- Source: design > Public surface (`closeGapAfter`)
- Level: persistence
- Unit under test: `JpaCardRepository.closeGapAfter`
- Technique: boundary
- Arrange: a column with the positions 0, 1, 3, 4; another column with 0 to 4
- Act: close the gap after position 2
- Expect: 0, 1, 2, 3; the other column and all `updated_at` are unchanged
- Must fail when: position 1 moves too

### C37: bulk changes see pending saves, and later reads see the bulk change
- Source: design > Loading cards (`flushAutomatically`, `clearAutomatically`), Card operations
- Level: persistence
- Unit under test: `JpaCardRepository.shiftPositions`, `detachLabel`
- Technique: ordering
- Arrange: without flushing: save two cards with a label, and read them once
- Act: shift them by +1, read; detach the label, read
- Expect: the new positions, and then no label and the new `updatedAt`
- Must fail when: the persistence context still returns the old card

### C38: boards that carry a label
- Source: design > Public surface (`findBoardIdsByLabelId`)
- Level: persistence
- Unit under test: `JpaCardRepository.findBoardIdsByLabelId`
- Technique: zero, one, many
- Arrange: label 1 on two cards of board 1 and one of board 2; label 2 on a card of board 3; label 3 unused
- Act: query each label
- Expect: {1, 2}, {3}, the empty set
- Must fail when: all boards of the owner are returned

### C39: detaching a label
- Source: design > Public surface (`detachLabel`)
- Level: persistence
- Unit under test: `JpaCardRepository.detachLabel`
- Technique: equivalence class
- Arrange: card 1 with the labels 1 and 2, card 2 with label 2, card 3 on another board with label 1; all with an old `updatedAt`
- Act: detach label 1 at a later time
- Expect: card 1 has label 2 and the new time; card 2 is unchanged; card 3 has no label and the new time; the label row still exists
- Must fail when: the times are set after the attachments are gone and match no card

### C40: the database keeps numbers and attachments unique
- Source: `cards` > Card numbers count up per board > Duplicate written past the application; design > Data model
- Level: persistence
- Unit under test: the constraint `cards_board_number_unique` and the primary key of `card_labels`
- Technique: break vector: duplicates
- Arrange: a stored card with number 1 and a label
- Act: native inserts of a card with the same board and number in another column; the same number on another board; the same card and label pair again
- Expect: rejected; accepted; rejected
- Must fail when: the constraint is missing, or covers the column instead of the board

### C41: the database checks number and position
- Source: design > Data model (check constraints)
- Level: persistence
- Unit under test: the checks on `cards`
- Technique: boundary
- Arrange: a board and a column
- Act: native inserts with number 0, position -1, and with number 1 and position 0
- Expect: rejected, rejected, accepted
- Must fail when: a check is missing

### C42: the database removes cards and attachments
- Source: `cards` > Cards are deleted with their column or board > Rows removed directly; design > Data model (`ON DELETE CASCADE`)
- Level: persistence
- Unit under test: the foreign keys of `cards` and `card_labels`
- Technique: state transition
- Arrange: two boards with two columns each and labeled cards in every column
- Act: parameterized native deletes: one column row; one board row; one label row
- Expect: exactly the cards of that column or board and their attachments are gone and all labels remain; for the label, only its attachments are gone and all cards remain
- Must fail when: a cascade exists only in JPA, so the native delete fails

### C43: the counter column
- Source: design > Data model (`boards.last_card_number`)
- Level: persistence
- Unit under test: `JpaBoardRepository`
- Technique: equivalence class
- Arrange: a native insert of a board row without `last_card_number`; a board saved with `lastCardNumber` 0
- Act: read the first; save the second again with 1,000,000,001 and read it
- Expect: 0; 1,000,000,001
- Must fail when: the column has no database default, or the mapper leaves the field out on update

### C44: label lookups by a set of IDs
- Source: design > Public surface (`findAllByIdsAndOwnerId`, `lockAllByIdsAndOwnerId`)
- Level: persistence
- Unit under test: `JpaLabelRepository`
- Technique: collection mix
- Arrange: two labels of the owner, one of another owner
- Act: both functions with the two own IDs, the foreign and a random ID; and with an empty set
- Expect: exactly the two own labels; an empty list
- Must fail when: the owner isn't part of the query

### C45: a card update doesn't block another reader of the label
- Source: design > Locks (shared lock, `FOR SHARE`); `labels` > Card updates can share a label > Label shared by two card updates
- Level: module integration (lock timeout 5s)
- Unit under test: `CardService.update`
- Technique: break vector: concurrency
- Arrange: a transaction holds the label row with `SELECT ... FOR SHARE`
- Act: attach the label to a card
- Expect: the update completes while that lock is still held
- Must fail when: the update takes the exclusive lock, so cards on different boards wait for each other

### C46: every wait for a label lock is bounded
- Source: design > Locks ("Every lock wait is bounded … This also bounds the wait of a label rename"); `labels` > Waits for a label are bounded > Label stays locked
- Level: module integration (lock timeout 300ms)
- Unit under test: `LabelService.update`, `LabelService.delete`, `CardService.update`
- Technique: every way a collaborator can fail
- Arrange: a card and a label; a transaction holds the label row with `FOR UPDATE`
- Act: parameterized: rename the label; delete it; attach it to the card
- Expect: each fails with `PessimisticLockingFailureException` within 5 seconds; after the release the label, the card and the board are unchanged
- Must fail when: `JpaLabelRepository` doesn't limit the wait, so the call hangs

### C47: the time is read after the lock is granted
- Source: design > Card operations ("reads `clock.instant()` once, after its last lock was granted"); `cards` > A change that waited uses the time after its wait > Change that waited; `labels` > Deleting a label removes it from cards
- Level: module integration
- Unit under test: `CardService.create/update/move/delete`, `LabelService.delete`
- Technique: break vector: time
- Arrange: a board with cards and a label on one; `holdBoardLock`
- Act: parameterized: start the operation, wait until it waits for the lock, move the clock forward, release
- Expect: the board's `updatedAt` and every time the operation sets are the later time
- Must fail when: the clock is read before the lock, so a later change can carry an earlier time

### C48: a failed create gives its number back
- Source: design > Numbering ("A rolled back create gives its number back"); `cards` > Card numbers count up per board
- Level: module integration
- Unit under test: `CardService.create`
- Technique: every way a collaborator can fail
- Arrange: card 1 exists; the next card save fails on purpose
- Act: create (fails), then create again
- Expect: the first fails and the board is unchanged; the second card has number 2 and position 1
- Must fail when: the counter is raised in a transaction of its own

### C49: a failed move changes nothing
- Source: `cards` > Card writes on one board run one after the other > Failure during a move; D10
- Level: module integration
- Unit under test: `CardService.move`
- Technique: every way a collaborator can fail
- Arrange: source A, B, C; target D, E; the next card save fails on purpose; advance the clock
- Act: move A to the target, position 0
- Expect: the move fails; `cardRepository.findAllByBoardId` returns exactly the cards as before, and `boardService.get` the same board and columns
- Must fail when: the position shifts run outside the transaction

### C50: a label delete that fails late changes nothing
- Source: `labels` > Deleting a label removes it from cards ("together or not at all")
- Level: module integration
- Unit under test: `LabelService.delete`
- Technique: every way a collaborator can fail
- Arrange: a label on cards of two boards; a board repository wrapper, in the style of `FailingColumnRepository`, whose second `save` fails; advance the clock
- Act: delete the label
- Expect: the delete fails; the label is still listed and both boards are as before
- Must fail when: the method isn't transactional, so the cards have lost the label and the label still exists

### C51: a card write gives up at the lock timeout
- Source: `cards` > Card writes on one board run one after the other > Lock wait ends at the timeout; design > Locks ("Every card write locks the board row first")
- Level: module integration (lock timeout 300ms)
- Unit under test: `CardService.create/update/move/delete`
- Technique: every way a collaborator can fail
- Arrange: a board with two cards; `holdBoardLock`
- Act: parameterized over the four writes, each with an effective change
- Expect: `PessimisticLockingFailureException`; after the release the board with its cards is unchanged, and the next create gets number 3
- Must fail when: one of the writes doesn't lock the board

### C52: the later label set replaces the earlier one
- Source: shared `domain-ordering` > Concurrent changes resolve as last write wins; D2 ("the later set wins")
- Level: module integration
- Unit under test: `CardService.update`
- Technique: break vector: concurrency
- Arrange: a card with label 1; `holdBoardLock`
- Act: line up an update to {1, 2} and then one to {1, 3}; release
- Expect: both succeed; the card carries exactly 1 and 3
- Must fail when: the difference is computed against labels read before the lock, so label 2 stays

### C53: a card create against a delete of its column
- Source: design > Request flow ("resolves everything again under the locks"); `cards` > Card writes on one board run one after the other ("together with that board's column changes")
- Level: module integration
- Unit under test: `CardService.create`
- Technique: state transition
- Arrange: a board; `holdBoardLock`
- Act: line up a delete of column X and then a create in X; release
- Expect: the delete succeeds; the create throws `ColumnNotFoundException`; no card is stored and `lastCardNumber` is still 0
- Must fail when: the column is read before the lock (a foreign key error instead)

### C54: a change that waited while its card was deleted
- Source: shared `domain-ordering` > Changes to a deleted card are not found; design > Request flow
- Level: module integration
- Unit under test: `CardService.update/move/delete`
- Technique: state transition
- Arrange: X has A, B, C; `holdBoardLock`
- Act: line up a delete of A and then, parameterized, an update, a move to Y or a second delete of A; release
- Expect: the first delete succeeds; the second operation throws `CardNotFoundException`; X holds B, C at 0, 1; A isn't stored
- Must fail when: the card is read before the lock, so it is recreated or the gap is closed twice

### C55: the range is checked against the columns under the lock
- Source: `cards` > Move validation ("as the columns are when the move is applied")
- Level: module integration
- Unit under test: `CardService.move`
- Technique: boundary
- Arrange: X has A; Y has D, E; `holdBoardLock`
- Act: line up a delete of E and then a move of A to Y, position 2; release
- Expect: the move throws `FieldOutOfRangeException` with min 0 and max 1; X holds A and Y holds D, with positions 0
- Must fail when: the cards are counted before the lock, which leaves a gap at position 1

### C56: a label delete locks its boards in ID order
- Source: design > Locks ("Boards, in ascending ID order")
- Level: module integration
- Unit under test: `LabelService.delete`
- Technique: ordering
- Arrange: two boards stored with the IDs `1…` and `2…` through the board repository (both below `8…`, where signed and string order agree), each with a card; the label is attached first to `2…` and then to `1…`
- Act: hold the lock of one board and start the delete; once it waits, try `SELECT ... FOR UPDATE NOWAIT` on the other. Once with `2…` held, once with `1…` held.
- Expect: with `2…` held, `1…` is already locked; with `1…` held, `2…` is still free. After the release the delete succeeds.
- Must fail when: boards are locked in the order the query returned them

### C57: reads are one snapshot
- Source: `boards` > A full board embeds its cards ("one consistent snapshot"); design > Board and label operations (`REPEATABLE_READ`)
- Level: module integration
- Unit under test: `BoardService.get`, `BoardService.listSummaries`
- Technique: break vector: concurrency
- Arrange: a board with two cards; wrappers over the column and card repositories that run an action once, right after the first (for `listSummaries`: right before the count) of their queries. The action runs on another thread, in its own transaction, and is awaited: move the clock forward, create a column and create a card in it.
- Act: load the board; in a second test list the summaries
- Expect: the result equals the state before the action: old `updatedAt`, no new column, no new card, count 2. A second read shows the new state.
- Must fail when: the default isolation level is used, so an old board comes with new cards or a new count

### C58: only boards that still have the label are touched
- Source: design > Board and label operations (`LabelService.delete`, second `findBoardIdsByLabelId`); D15; `labels` > Deleting a label removes it from cards
- Level: unit
- Unit under test: `LabelService.delete`
- Technique: decision table
- Arrange: the label is on one card of board X, on two cards of board Y and on one card of board Z. `FakeBoardRepository` gets a hook that runs when a board is locked, before the board is read. It stands for the change the delete waited for: for X it takes the label off the only card, for Y off one of the two cards; each time it sets that card's and the board's `updatedAt` to T1. For Z it does nothing. The test sets the clock to T2 before Act, and T1 is a fixed time before it.
- Act: delete the label
- Expect: X and its card have T1. Y has T2, its card that lost the label earlier has T1 and the other one T2. Z and its card have T2. No card carries the label, and the label is gone.
- Must fail when: the second read is missing (X gets T2), any change among the boards stops all touches (Y or Z keeps its old time), or the board read before the lock is saved

## Changes to existing tests

The spec changes make some existing assertions wrong. They belong to the test-writer, because the implementer may not edit test code. Design > Scaffold without breaking existing tests says when each one changes.

With the group that changes `BoardDto` and `BoardSummaryDto`:

- `BoardE2eTest`: the board list is compared with `board - "columns"` in five places. It becomes that plus `"cardCount" to 0` (`boards` > Board representations). A92 replaces the list item test.
- `ColumnE2eTest`: where a column from a full board is compared with a column from a column endpoint, compare without `cards` (`boards` > Column responses have no cards).
- `OpenApiSnapshotTest`, board schemas: `cardCount` is required in the list item, and the items of `columns` are no longer the schema of the column endpoints (A88, A89).
- `BoardDtoMappersTest`: the tests that construct `BoardDto` or `BoardSummaryDto`, or pin the fields of the latter, read fields that both shapes have. The list order test maps `BoardSummary` values through `List<BoardSummary>.toBoardListDto()`.
- `BoardServiceTest` and `BoardConcurrencyIntegrationTest`: `list(owner)` becomes `listSummaries(owner)`.

With the group that needs the new parameters:

- `BoardServiceTest`, `ColumnServiceTest`, `BoardControllerTest` and `ColumnControllerTest` pass a `FakeCardRepository` to `BoardService`. `LabelServiceTest` and `LabelControllerTest` pass the board and card fakes to `LabelService`.
- `JpaLabelRepositoryTest` imports `BoardConfig` and sets `cardigan.board.lock-timeout`.

## Deliberately not planned

- 413 and 415 for card requests: the filter and the media type check don't depend on the route and have their own tests. A76 covers their documentation.
- `lastCardNumber` at the 32-bit maximum: design > Risks accepts it as out of reach.
- The snapshot comparison itself: `OpenApiSnapshotTest` already fails until the implementer regenerates `openapi.json`.
