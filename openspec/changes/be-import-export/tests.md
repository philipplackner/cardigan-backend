# Test plan: be-import-export

<!-- Written by the tdd-test-designer agent from the change's planning
     artifacts only. Every test states where its expected result comes from.
     A test that asserts something no artifact states is a bug in this plan. -->

Scope: the `Workflow` line in decisions.md makes the whole change test-first.

## Conventions used below

- **Sources.** `bie` is this change's delta spec `board-import-export`. `shared x` is spec `x` in `cardigan-shared-specs`. `design` and `D<n>` are `design.md` and `decisions.md` of this change.
- **E2E** is the HTTP API in `:app`. Suggested classes: `BoardExportE2eTest` (A01-A09), `BoardImportE2eTest` (A10-A32, A54, A55, A57), `BoardImportSizeE2eTest` (A33-A41, A56, A58), `BoardImportLoggingE2eTest` (A42, A43, A59), `BoardImportConcurrencyE2eTest` (A44-A50, A60, A61), all extending `CardApiE2eTest` for its board, card, label and race helpers, and `BoardFileOpenApiSnapshotTest` extending `OpenApiDocumentTest` (A51-A53). Files, requests and expected bodies are written as JSON, never with the change's classes.
- **Multipart helper.** `E2eTest` gets a helper that builds a multipart body byte by byte from a list of parts (name, optional file name, optional content type, bytes) and sends it with `raw`, with a `Content-Length` or chunked. It can also return the bytes, so a test can cut them or fill them to an exact size. "Import F" means: `POST /api/v1/boards/import` with F as the part `file`, the file name `board.json`, and no `key` part unless one is named.
- **File F** is the base file of all import tests. Tests change one thing in it.
  - `format` `cardigan.board`, `formatVersion` 1, `exportedAt` `2025-01-02T03:04:05.678Z`
  - board `Roadmap`, key `CRD`, labels `Bug` `RED` and `Docs` `TEAL`
  - column `To do` with the cards 109 `Ship it` (no labels, description `""`) and 3 `Fix login` (labels `Bug`)
  - column `Done` with the card 7 `Write docs` (description `a\nb`, labels `Docs`, `Bug`)
  - every card has a `createdAt` and an `updatedAt` in 2025
- **"422"** means `assertProblem(INVALID_EXPORT_FILE)` with an empty `fieldErrors`. Field errors of a 400 or 409 are compared as whole objects in any order, so a missing `min` or an extra entry fails.
- **"Nothing is stored"** means that the row counts of `boards`, `columns`, `cards`, `card_labels` and `labels` in `board_service`, over all users, are the same before and after Act.
- **Time.** The clock moves only when a test moves it. "One minute later" is `oneMinuteLater()`. A test that sets another date sets it before `signIn`, so the token is valid.
- **Open transaction (E2E).** A helper opens a JDBC connection from the app's `DataSource` with auto-commit off, runs one statement, and ends with a commit or a rollback, also when the test fails. "Wait until n sessions wait" polls `pg_stat_activity` for `wait_event_type = 'Lock'`, as `lineUp` does, for at most 3 seconds.
- **Module integration** tests extend `BoardIntegrationTest` and set `cardigan.board.lock-timeout`. "Paused import" means that a hook in the failing card adapter's `insertAll` stops the first import after its labels were resolved, until the test releases it. Every `Future.get` has a limit, and pauses are released in a `finally`.
- **Unit** tests of `BoardFileReader` read F as bytes and expect `InvalidExportFileException` with the named `path` and `rule` unless the test says otherwise.

Scenarios that HTTP can't trigger (a failing write, a pause between two reads, a changed time limit) have only `C` tests.

### Changes to existing test code

- `RequestSizeLimitE2eTest`: ``no form content filter and no multipart resolver exist`` is replaced by C06. The other tests of the class stay unchanged.
- `TickingClock` in `OneTimePerRequestTest.kt` becomes `internal`, so C31 can use it.
- `LogCapture` in `:common` also exposes the events of all levels.
- `FakeLabelRepository`, `FakeColumnRepository` and `FakeCardRepository` implement the new repository methods. `FakeLabelRepository.insertAllUnlessNameUsed` skips used name keys.
- `BoardIntegrationTest`: `FailingCardRepository.insertAll` can store some cards and then throw, or run a hook first. `FailingColumnRepository.insertAll` can throw. A label adapter of the same kind has hooks after `lockAllByNameKeysAndOwnerId` and after `insertAllUnlessNameUsed`. The private lock holder becomes a helper that keeps any action's transaction open until it is released with a commit or a rollback.
- `CardApiE2eTest`: `awaitWaiting` becomes `protected`.

## Coverage

### `board-import-export`

| Spec > Requirement > Scenario | Tests |
|---|---|
| `bie` > Export endpoint > Board exported | A01 |
| `bie` > Export endpoint > Exact fields and order | A02, C24 |
| `bie` > Export endpoint > Empty board | A03 |
| `bie` > Export endpoint > Date around midnight | A04, C25 |
| `bie` > Export endpoint > Nothing changes | A05 |
| `bie` > Only the owner can export a board > Another user's board | A06, C33 |
| `bie` > Only the owner can export a board > Malformed board ID | A06 |
| `bie` > Only the owner can export a board > No token | A07 |
| `bie` > Export reads one snapshot > Card created during the export | C45 |
| `bie` > Import endpoint > Board imported | A10, C28 |
| `bie` > Import endpoint > Round trip | A11 |
| `bie` > Import endpoint > One time for everything | A12, C31 |
| `bie` > Import endpoint > Next card number | A13, C32 |
| `bie` > Import endpoint > File without cards | A13 |
| `bie` > Import endpoint > No token | A08 |
| `bie` > Parts of an import request > File part without a file name | A17 |
| `bie` > Parts of an import request > Misleading content type | A17 |
| `bie` > Parts of an import request > Long file name | A17 |
| `bie` > Parts of an import request > Two file parts | A18, C26 |
| `bie` > Parts of an import request > Key in the query string | A19, C26 |
| `bie` > Parts of an import request > Unknown part | A20 |
| `bie` > Limits on extra parts > Oversized extra part | A56 |
| `bie` > Limits on extra parts > Too many parts | A56 |
| `bie` > Parts of an import request (key is UTF-8, nothing written to disk) | C26, C05 |
| `bie` > Request parts are checked before the file content > Invalid key and invalid file | A21 |
| `bie` > Request parts are checked before the file content > Missing file and invalid key | A22, C27 |
| `bie` > Request parts are checked before the file content > Empty file part | A23 |
| `bie` > Request parts are checked before the file content > Invalid file and used key | A24 |
| `bie` > Key part rules > Lowercase key part | A25 |
| `bie` > Key part rules > Empty key part | A26, C27 |
| `bie` > Key part rules > Broken key in the file | A27, C08 |
| `bie` > Strict reading of the file > Null description | A28, C11 |
| `bie` > Strict reading of the file > Null entry | A28, C11 |
| `bie` > Strict reading of the file > Fraction | A28, C10 |
| `bie` > Strict reading of the file > Number as text | A28, C10 |
| `bie` > Strict reading of the file > Content after the JSON | A28, C22 |
| `bie` > Strict reading of the file > JSON that is not an object | A28, C10, C11 |
| `bie` > Unusual but readable files > Field sent twice | A54, C47 |
| `bie` > Unusual but readable files > Byte order mark | A54 |
| `bie` > Unusual but readable files > Too deep nesting | A55, C09 |
| `bie` > Checking an upload takes time in proportion to its size > Combining marks in an unfavorable order | A57, C48 |
| `bie` > Checking an upload takes time in proportion to its size > Characters that decompose into several marks | A57, C48 |
| `bie` > Checking an upload takes time in proportion to its size > Combining marks in the key part | A57, C48 |
| `bie` > Limit on card-label links > At the limit | A30 |
| `bie` > Limit on card-label links > One link over | A31, C19 |
| `bie` > Limit on card-label links > Repeated names count once | A32 |
| `bie` > Limit on card-label links (export has no such limit) | A09 |
| `bie` > Import request size > File at the limit | A33 |
| `bie` > Import request size > One byte over | A34 |
| `bie` > Import request size > Whole request too large | A35 |
| `bie` > Import request size > 6 MB file | A36 |
| `bie` > Multipart is parsed only for the import > Multipart to a JSON endpoint | A37, C03 |
| `bie` > Multipart is parsed only for the import > Large body to another endpoint | A38 |
| `bie` > Multipart is parsed only for the import > Chunked form to a public endpoint | A58, C49 |
| `bie` > Multipart is parsed only for the import > JSON to the import | A39 |
| `bie` > Broken multipart bodies > No boundary | A40, C02 |
| `bie` > Broken multipart bodies > Body ends early | A41 |
| `bie` > Rejected files are logged without their content > Over-limit title | A42, C01, C13 |
| `bie` > Rejected files are logged without their content > Wrong type | A43, C10 |
| `bie` > Rejected files are logged without their content > Failed write | A59 |
| `bie` > Failed imports store nothing > Failure after part of the cards | C38 |
| `bie` > Failed imports store nothing > Used key with new labels | A16, C29 |
| `bie` > Failed imports store nothing > Two imports with the same key | A44 |
| `bie` > Failed imports store nothing > Key taken while the import runs | A60 |
| `bie` > Imports adapt to label changes > Label created meanwhile | A45, C39 |
| `bie` > Imports adapt to label changes > Label deleted meanwhile | A46, C39 |
| `bie` > Imports adapt to label changes > Two imports with the same new labels | A47 |
| `bie` > Imports adapt to label changes > Overlapping new labels in opposite order | A61 |
| `bie` > Imports adapt to label changes (rename and recolor) | C39 |
| `bie` > An import holds its labels until it ends > Label delete during an import | A48, C41 |
| `bie` > An import holds its labels until it ends > Locked label | A49, C40 |
| `bie` > An import holds its labels until it ends > Card update with the same label | A50, C42 |
| `bie` > Creating a label or board that a running import is storing > Label name taken by a running import | C51 |
| `bie` > Creating a label or board that a running import is storing > Board key used by an import that fails | C51 |
| `bie` > Time limit for the database work > Import over the limit | C43, C05 |
| `bie` > Time limit for the database work > Export over the limit | C44, C05 |
| `bie` > Import and export operations in the API document > Export operation | A51 |
| `bie` > Import and export operations in the API document > Import operation | A52 |
| `bie` > Import and export operations in the API document > Import request schema | A53, C04 |

### `error-responses`

Only "Oversized body with Content-Length" changes. The other scenarios keep their existing tests.

| Requirement > Scenario | Tests |
|---|---|
| Errors raised outside controllers use the same body > Oversized body with Content-Length | A33, A38, and the existing test of `RequestSizeLimitE2eTest` for 307,200 bytes |

### Shared `board-export-format`

Only scenarios that the table above doesn't already contain.

| Requirement > Scenario | Tests |
|---|---|
| Export file identifies its format and version > Export header | A02 |
| Export file contains the complete board > Unused label; Empty column | A02 |
| Exported cards > Card in the file | A02 |
| Export download > Board over the import limit | A09 |
| Import item limits > Too many labels | A28, C19 |
| Import is all or nothing > One invalid card | A28 |
| Unreadable or unsupported files > Not JSON; Future version | A28, C09, C12 |
| Unreadable or unsupported files > Extra field | A29, C23 |
| Import validates every rule of the domain > Title too long; Unknown color; Color in the wrong letter case | A28, C13, C14, C15 |
| Missing and wrong-typed values in the file > Missing required field; Wrong-typed field | A28, C10, C11 |
| Missing and wrong-typed values in the file > Missing description; Broken timestamp | A29, C23 |
| Card numbers in the file > Duplicate number; Number too large; Number zero | A28, C16, C17 |
| Card labels must be declared in the file > Undeclared label; Duplicate declared label | A28, C18 |
| Card labels must be declared in the file > Duplicate label on a card | A15, C07 |
| Labels are reused by name on import > Existing label reused; New label created | A15, C30 |
| Imported board key and clashes > Key clash; Retry with another key | A16 |
| Imported board key and clashes > Invalid key part | A21, C27 |
| Imported board structure > File without columns | A14 |
| Imported data gets new identity and times > Old timestamps | A12 |

### Decisions in the design with their own promise

| Decision | Tests |
|---|---|
| Order of the checks inside the file | C21 |
| `path` and `rule` of a rejected file (D13 for `null`) | C08-C20 |
| Number of round trips doesn't grow with every card (D10) | C46 |
| Entries past the item limits are skipped without building objects | C50 |
| An import at the item limits works within the time limits | A30 |
| Bulk insert of columns and cards in batches of 1,000 | C34 |
| Label lookup by name key, and insert that skips used names | C35, C36 |
| New repository methods do nothing for empty input | C37 |
| One resolver bean, only for the configured path | C03, C06 |

## Acceptance tests

### A01: an export is a JSON download named after key and date
- Source: `bie` > Export endpoint > Board exported
- Level: E2E
- Arrange: clock at `2026-11-04T10:00:00Z`. Board `Roadmap` `CRD` with two columns, cards and labels.
- Act: `GET /api/v1/boards/{boardId}/export`
- Expect: 200. The content type is `application/json`. `Content-Disposition`, parsed with Spring's `ContentDisposition.parse`, has the type `attachment` and the file name `CRD-2026-11-04.json`. The body is a JSON object with `format` `cardigan.board`.
- Must fail when: the header is missing or `inline`, or the body is written as a quoted JSON string because the operation is documented as a string

### A02: the file has exactly the documented content
- Source: `bie` > Export endpoint > Exact fields and order; shared `board-export-format` > Export file has no identifiers or positions > Exact fields; shared `api-conventions` > Timestamps are UTC strings with milliseconds, Label list order
- Level: E2E
- Arrange: clock at a whole second. Labels created as `frontend`, `Bug`, `api`, `unused`, each with its own color. Columns `A`, `B`, `C`, then C is moved to position 0. Three cards in A, the last one moved to position 0. One card carries all three labels, one has the description `a\nb`. One minute later the title of one card is changed. One minute later again is the export.
- Act: export
- Expect: the whole parsed body equals one literal map: `exportedAt` is the time of the export with `.000Z`, `board.labels` is `api`, `Bug`, `frontend` with `name` and `color` only, the columns are C, A, B (B with `cards` `[]`), the cards are in position order with their numbers, full descriptions, label names in the same order, and their own `createdAt` and `updatedAt`
- Must fail when: an `id` or `position` is in the file, `unused` is listed, cards come in number order, or `updatedAt` holds the export time

### A03: a board without columns exports two empty arrays
- Source: `bie` > Export endpoint > Empty board
- Level: E2E
- Arrange: new board, all three columns deleted
- Act: export
- Expect: 200, `board` equals `name`, `key`, `labels` `[]` and `columns` `[]`
- Must fail when: empty lists are left out of the JSON or the export fails without columns

### A04: file name and exportedAt change together at midnight UTC
- Source: `bie` > Export endpoint > Date around midnight
- Level: E2E
- Arrange: clock at `2026-11-04T23:59:59.999Z`, one board
- Act: export, move the clock one millisecond, export again
- Expect: file names with `2026-11-04` and `2026-11-05`; each equals the first ten characters of its file's `exportedAt`
- Must fail when: the name is built from the board's `updatedAt` or from the system clock

### A05: an export changes nothing
- Source: `bie` > Export endpoint > Nothing changes
- Level: E2E
- Arrange: board with a labeled card; read board, board list and label list; one minute later
- Act: export
- Expect: board, board list and label list are equal to before, including every `updatedAt`
- Must fail when: the export goes through a write path that touches the board

### A06: a board that isn't the user's own is 404
- Source: `bie` > Only the owner can export a board > Another user's board, Malformed board ID
- Level: E2E, parameterized
- Arrange: user A has a board, user B is signed in
- Act: B exports A's board ID, a random UUID, `abc`, and the ID of one of B's own boards that starts with a zero, with that zero left out (insert that board by SQL)
- Expect: all four are 404 `NOT_FOUND` with equal bodies and no `Content-Disposition`
- Must fail when: the board is loaded without its owner, or the endpoint takes the ID as a plain string

### A07: export without a token is 401
- Source: `bie` > Only the owner can export a board > No token
- Level: E2E
- Arrange: an existing board
- Act: export it without a token
- Expect: 401 `UNAUTHENTICATED`
- Must fail when: the route is public

### A08: import without a token is 401, whatever its size
- Source: `bie` > Import endpoint > No token; shared `api-errors` > Error precedence
- Level: E2E, parameterized: F, and a file of 6 MB
- Arrange: -
- Act: import without a token
- Expect: 401 `UNAUTHENTICATED`, nothing is stored
- Must fail when: the route is public, or the size is checked before the token

### A09: a board over every import limit still exports completely
- Source: shared `board-export-format` > Export download > Board over the import limit; `bie` > Limit on card-label links ("Export SHALL NOT have this limit")
- Level: E2E
- Arrange: a board with 2,001 cards with descriptions of 3,000 characters and 5 labels each (10,005 links), inserted by SQL
- Act: export
- Expect: 200, the body is larger than 5,242,880 bytes, and the file has 2,001 cards with 5 labels each
- Must fail when: the export checks the import limits or cuts the list

### A10: an import returns the full board that is stored
- Source: `bie` > Import endpoint > Board imported; shared `board-export-format` > Imported board structure
- Level: E2E
- Arrange: the user has the label `bug` `BLUE`, created one minute earlier
- Act: import F, then `GET` the board and the board list
- Expect: 201. The body has exactly the fields of a full board: name, key, the columns `To do` and `Done` at 0 and 1 (no default column), the cards 109, 3 and 7 in file order with positions from 0, and full label objects in name order (`bug`, `Docs` on card 7). All IDs are lowercase UUIDs and none appears twice for two entities. `GET` returns an equal body. The list has one entry for the board with `cardCount` 3.
- Must fail when: the response is built from the file and shows `Bug` `RED`, positions start at 1, cards are sorted by number, or the label order differs between response and `GET`

### A11: exporting an imported board gives the same file
- Source: `bie` > Import endpoint > Round trip
- Level: E2E
- Arrange: user A has the board `CRD` with two columns of the same name, an empty column, moved cards, a deleted card in the middle of the numbers, a title `👨‍👩‍👧 看板 "x"`, a description with tabs and line breaks, and the labels `Äpfel`, `ｚ`, `😀`, `Zebra`. User B has nothing.
- Act: A exports, B imports the exact bytes one minute later, B exports
- Expect: 201, and both files are equal after `exportedAt`, `createdAt` and `updatedAt` are removed
- Must fail when: any field or order is lost on either side, or the key is treated as unique over all users

### A12: everything gets the time of the import
- Source: `bie` > Import endpoint > One time for everything; shared `board-export-format` > Imported data gets new identity and times > Old timestamps
- Level: E2E
- Arrange: one minute later than sign-in
- Act: import F
- Expect: `createdAt` and `updatedAt` of the board, both columns, all cards and both labels (also in `GET /api/v1/labels`) are the current time
- Must fail when: the timestamps of the file are used for cards or the board

### A13: the next card gets a number above the highest in the file
- Source: `bie` > Import endpoint > Next card number, File without cards; shared `board-export-format` > Card numbers in the file
- Level: E2E, parameterized
- Arrange: F (cards 109, 3, 7, so the highest is neither last nor equal to the count); F whose columns have no cards; F with only the card 1,000,000,000
- Act: import, delete the card with the highest number if there is one, create a card
- Expect: the new numbers are 110, 1 and 1,000,000,001
- Must fail when: the counter is set to the number of cards or to the last card's number, or is computed from the cards that exist

### A14: a file without columns gives a board without columns
- Source: shared `board-export-format` > Imported board structure > File without columns
- Level: E2E
- Arrange: F with `columns` `[]` and `labels` `[]`
- Act: import, then `GET` the board
- Expect: 201, `columns` is `[]` in both
- Must fail when: the import goes through the normal board create with its three default columns

### A15: file labels reuse the user's labels by name
- Source: shared `board-export-format` > Labels are reused by name on import, Card labels must be declared in the file > Duplicate label on a card
- Level: E2E
- Arrange: the user has `bug` `BLUE`. F, where card 3 lists `Bug`, `bug` and ` BUG `.
- Act: import one minute later, then list the labels
- Expect: 201. Card 3 carries `bug` `BLUE` once, with the existing ID and unchanged times. The label list has exactly `bug` (unchanged) and `Docs` `TEAL`.
- Must fail when: the existing label is recolored or renamed, a second label is created, or the repeated names break the import

### A16: a used key is 409, and a key part solves it
- Source: `bie` > Failed imports store nothing > Used key with new labels; shared `board-export-format` > Imported board key and clashes > Key clash, Retry with another key
- Level: E2E
- Arrange: the user has an empty board `CRD` and no labels
- Act: import F; import F with the `key` part `CRDB`
- Expect: the first is 409 `CONFLICT` with exactly `key` `ALREADY_USED`, and nothing is stored, so no label exists. The second is 201 with the key `CRDB` and all cards. The old board is unchanged.
- Must fail when: labels are committed before the key is checked, or the `key` part is checked for use but the file's key is stored

### A17: the headers of the parts don't matter
- Source: `bie` > Parts of an import request > File part without a file name, Misleading content type, Long file name; the requirement text for `key`
- Level: E2E, parameterized
- Arrange: F as `file` in these forms: padded to 3 MB and without a file name; content type `image/png` with the file name `photo.png`; a file name of 255 `😀`; F with a `key` part `CRDB` that has the file name `key.bin` and the content type `application/octet-stream`
- Act: import
- Expect: 201 each; the last board has the key `CRDB`
- Must fail when: Spring's `MultipartFile` is used (no file name means no file), form fields have Tomcat's 2 MB limit, part headers have 512 bytes, or `key` is read as a request parameter only

### A18: the first part with a name wins
- Source: `bie` > Parts of an import request > Two file parts, and the requirement text ("the first part named `key`")
- Level: E2E, parameterized
- Arrange: two `file` parts with the keys `AAA` and `BBB`; one file with the two `key` parts `AAA` and `BBB`
- Act: import
- Expect: 201 with the key `AAA` each, and the user has one new board
- Must fail when: parts are collected into a map and the last one wins

### A19: a key in the query string is ignored
- Source: `bie` > Parts of an import request > Key in the query string
- Level: E2E, parameterized: without a `key` part, and with the `key` part `CRDB`
- Arrange: F
- Act: import to `/api/v1/boards/import?key=ZZZ`
- Expect: 201 with the key `CRD`, and with `CRDB`
- Must fail when: `key` is read with `getParameter` or `@RequestParam`, where the query value comes first

### A20: other parts are ignored
- Source: `bie` > Parts of an import request > Unknown part
- Level: E2E
- Arrange: F plus a part `note` before and one after the file
- Act: import
- Expect: 201, and the board is the one of F
- Must fail when: unknown parts are rejected or the first part is taken as the file

### A21: an invalid key is reported before an invalid file
- Source: `bie` > Request parts are checked before the file content > Invalid key and invalid file
- Level: E2E
- Arrange: the bytes of a small PNG
- Act: import it with the `key` part `C1`
- Expect: 400 `VALIDATION_FAILED` with exactly `key` `INVALID_FORMAT`
- Must fail when: the file is read before the parts are validated (422)

### A22: a missing file and an invalid key are reported together
- Source: `bie` > Request parts are checked before the file content > Missing file and invalid key
- Level: E2E
- Arrange: -
- Act: import with only the `key` part `C`
- Expect: 400 `VALIDATION_FAILED` with exactly `file` `REQUIRED` and `key` `TOO_SHORT` `min` 2
- Must fail when: the missing part is answered by the framework on its own, as `MALFORMED_REQUEST` or with only one field error

### A23: an empty file part is an invalid file, not a missing one
- Source: `bie` > Request parts are checked before the file content > Empty file part
- Level: E2E
- Arrange: a `file` part with 0 bytes
- Act: import
- Expect: 422
- Must fail when: an empty part counts as missing (400)

### A24: an invalid file is reported before a used key
- Source: `bie` > Request parts are checked before the file content > Invalid file and used key
- Level: E2E
- Arrange: the user has a board `CRDB`; F with a title of 201 characters
- Act: import with the `key` part `CRDB`
- Expect: 422
- Must fail when: the key is looked up before the file is checked (409)

### A25: the key part is normalized
- Source: `bie` > Key part rules > Lowercase key part
- Level: E2E
- Arrange: F
- Act: import with the `key` part `" crdb "`
- Expect: 201 with the key `CRDB`
- Must fail when: the raw part is stored or rejected

### A26: an empty key part doesn't fall back to the file's key
- Source: `bie` > Key part rules > Empty key part
- Level: E2E, parameterized: empty, and three spaces
- Arrange: F
- Act: import with that `key` part
- Expect: 400 `VALIDATION_FAILED` with exactly `key` `REQUIRED`, nothing is stored
- Must fail when: a blank part is treated as absent (201 with `CRD`)

### A27: with a key part, the file's key is never looked at
- Source: `bie` > Key part rules > Broken key in the file
- Level: E2E, parameterized: `board.key` missing, `"C1"`, `12`
- Arrange: F with that key
- Act: import with the `key` part `CRDB`
- Expect: 201 with the key `CRDB`
- Must fail when: the file is fully checked before the part replaces its key, or the field is typed as a string

### A28: an invalid file is 422 without a hint and stores nothing
- Source: `bie` > Strict reading of the file (all scenarios); shared `board-export-format` > Unreadable or unsupported files, Import item limits > Too many labels, Import is all or nothing > One invalid card, Import validates every rule of the domain, Missing and wrong-typed values in the file, Card numbers in the file, Card labels must be declared in the file
- Level: E2E, parameterized
- Arrange: F with exactly one change per case:
  - strict reading: `description` `null`; `null` in `columns`, in `cards`, in a card's `labels`; `formatVersion` `1.0`; `number` `7.0`; `number` `"7"`; F followed by a second F; F followed by ` end`; the whole file `[]`, `null`, `"cardigan.board"`
  - file: a PNG; `formatVersion` 2; 501 labels
  - values: a title of 201 characters; the colors `MAGENTA` and `Teal`; a card without `title`; `description` `123`; 50 valid cards and one with an empty title
  - references: the number 7 twice; the numbers 0 and 9007199254740993; a card label `Urgent` that isn't declared; the labels `Bug` and `bug`
- Act: import
- Expect: 422 for every case, nothing is stored
- Must fail when: a parser or mapping error surfaces as 400 or 500, the cause appears in `fieldErrors`, or labels are stored before the cards are checked

### A29: what isn't checked doesn't stop an import
- Source: shared `board-export-format` > Unreadable or unsupported files > Extra field, Missing and wrong-typed values in the file > Missing description, Broken timestamp
- Level: E2E, parameterized: an unknown field on a card; a card without `description`; `"createdAt": "yesterday"`; a file without any timestamp
- Arrange: F with that change
- Act: import
- Expect: 201 with all cards; the card without a description has `description` `""`
- Must fail when: the reader fails on unknown fields or parses timestamps

### A54: a field sent twice and a byte order mark are accepted
- Source: `bie` > Unusual but readable files > Field sent twice, Byte order mark; D14
- Level: E2E, parameterized
- Arrange: F, where the first card has `"title": "One"` and after it `"title": "Two"`; F after the bytes `EF BB BF`
- Act: import
- Expect: 201. The first card has the title `Two` in the first case, and the board is the one of F in the second.
- Must fail when: the reader rejects duplicate fields or keeps the first one, or the file is decoded to a string that still starts with U+FEFF

### A55: a file nested too deep is invalid, not an internal error
- Source: `bie` > Unusual but readable files > Too deep nesting; D14
- Level: E2E, with captured output
- Arrange: F with an unknown root field that holds 100,000 nested arrays, correctly closed
- Act: import
- Expect: 422, nothing is stored, and no `ERROR` line in the log
- Must fail when: the parser's limit error isn't caught together with syntax errors and becomes a 500

### A30: a file at every item limit is imported
- Source: `bie` > Limit on card-label links > At the limit; shared `board-export-format` > Import item limits; design > Risks ("One test imports a file at the item limits")
- Level: E2E
- Arrange: a file with 200 columns, 500 labels and 20,000 cards, where 2,000 cards have 5 different labels each (10,000 links)
- Act: import, then read the board list and count rows by SQL
- Expect: 201. `cardCount` is 20,000. The tables hold 200 columns, 500 labels and 10,000 links of this board.
- Must fail when: a limit is off by one, rows are lost between two batches, or every row costs its own round trips and the time limit is reached

### A31: one link over the limit is 422
- Source: `bie` > Limit on card-label links > One link over
- Level: E2E
- Arrange: 2,000 cards with 5 different labels each, and one more card with one label
- Act: import
- Expect: 422, nothing is stored
- Must fail when: the limit is per card or missing

### A32: names of the same label count as one link
- Source: `bie` > Limit on card-label links > Repeated names count once
- Level: E2E
- Arrange: 2,000 cards with 5 different labels each; one of them lists `bug` in addition to `Bug`
- Act: import
- Expect: 201
- Must fail when: entries of `labels` are counted instead of different labels

### A33: a file of exactly 5 MB is accepted
- Source: `bie` > Import request size > File at the limit; Parts of an import request (a part without a file name)
- Level: E2E, parameterized: `Content-Length`, chunked, and `Content-Length` without a file name
- Arrange: F with an unknown root field `pad` that fills it to exactly 5,242,880 bytes
- Act: import
- Expect: 201
- Must fail when: the limit is applied to the whole request, `>=` is used, or form fields have a lower limit

### A34: a file one byte over 5 MB is 413
- Source: `bie` > Import request size > One byte over
- Level: E2E, parameterized like A33
- Arrange: F padded to 5,242,881 bytes
- Act: import
- Expect: 413 `PAYLOAD_TOO_LARGE`, nothing is stored
- Must fail when: only the request size is limited (the 64 KB of overhead let the file through), or the parser's limit error becomes 400 or 500

### A35: the whole request has its own limit
- Source: `bie` > Import request size > Whole request too large; shared `board-export-format` > Import size limits
- Level: E2E, parameterized: request size 5,308,416 and 5,308,417 bytes, each with `Content-Length` and chunked
- Arrange: F and two `note` parts of about 2.6 MB that fill the request to the exact size
- Act: import
- Expect: 201 at the limit. One byte over is 413 `PAYLOAD_TOO_LARGE`, and nothing is stored.
- Must fail when: only single parts are limited, or chunked requests aren't counted

### A36: a client that sends up to 10 MB receives the 413
- Source: `bie` > Import request size > 6 MB file, and the requirement text; D9 ("on every path")
- Level: E2E, parameterized: import of a 6 MB file with `Content-Length` and chunked; an import request of 10,485,760 bytes; 6 MB of JSON to `POST /api/v1/boards`
- Arrange: -
- Act: send the whole body, then read the response
- Expect: 413 `PAYLOAD_TOO_LARGE` with a problem-details body each time. A connection error fails the test.
- Must fail when: the server closes the connection after 2 MB of unread body

### A37: multipart to another endpoint is 415
- Source: `bie` > Multipart is parsed only for the import > Multipart to a JSON endpoint
- Level: E2E
- Arrange: a small multipart body with F as `file`
- Act: send it to `POST /api/v1/boards`
- Expect: 415 `UNSUPPORTED_MEDIA_TYPE`, nothing is stored
- Must fail when: create accepts form data

### A38: other endpoints keep the 256 KB limit
- Source: `bie` > Multipart is parsed only for the import > Large body to another endpoint
- Level: E2E
- Arrange: a valid create body, padded to 262,145 bytes
- Act: send it to `POST /api/v1/boards`
- Expect: 413 `PAYLOAD_TOO_LARGE`, nothing is stored
- Must fail when: the higher limit is set for all board paths or as the new default

### A39: the import accepts only multipart/form-data
- Source: `bie` > Multipart is parsed only for the import > JSON to the import; design > Request flow of an import, step 4
- Level: E2E, parameterized: F as `application/json`; a multipart body sent as `multipart/mixed` with its boundary; `file=x` as `application/x-www-form-urlencoded`
- Arrange: -
- Act: `POST /api/v1/boards/import`
- Expect: 415 `UNSUPPORTED_MEDIA_TYPE`, nothing is stored
- Must fail when: the mapping has no `consumes`, or a multipart type other than form data reaches the parser and becomes 400

### A40: multipart without a boundary is malformed
- Source: `bie` > Broken multipart bodies > No boundary
- Level: E2E, with captured output
- Arrange: the body of a valid import
- Act: send it with the content type `multipart/form-data`
- Expect: 400 `MALFORMED_REQUEST` with an empty `fieldErrors`, and no `ERROR` line in the log
- Must fail when: the parser's exception has no mapping (500 with a logged stack trace)

### A41: a body that ends early is malformed and stores nothing
- Source: `bie` > Broken multipart bodies > Body ends early
- Level: E2E, with captured output
- Arrange: a valid import whose bytes stop in the middle of the `file` part; `Content-Length` is the length that is really sent
- Act: send it
- Expect: 400 `MALFORMED_REQUEST` with an empty `fieldErrors`, nothing is stored, and no `ERROR` line in the log
- Must fail when: the incomplete part is used as the file (422), or the failure is a 500

### A42: a rejected file is logged with path and rule only
- Source: `bie` > Rejected files are logged without their content > Over-limit title
- Level: E2E, with captured output
- Arrange: F, where the first card of the second column has the title `zq9x-marker` repeated to 201 characters
- Act: import
- Expect: 422. Exactly one log line contains `board.columns[1].cards[0].title`. It is at level INFO and contains `TOO_LONG`. `zq9x` is nowhere in the output. The response body contains neither the path nor the rule.
- Must fail when: nothing is logged, it is logged as a warning, or the value is part of the message

### A43: parser messages don't leak file content into the log
- Source: `bie` > Rejected files are logged without their content > Wrong type, and the requirement text
- Level: E2E, with captured output, parameterized
- Arrange: F with a third card in the first column that has `"number": "zq9x"`; a file that is only the text `zq9x`
- Act: import
- Expect: 422. One INFO line contains `board.columns[0].cards[2].number` in the first case; one INFO line exists for the second. `zq9x` is nowhere in the output.
- Must fail when: the message of the JSON parser, which quotes the value, is logged

### A44: of two simultaneous imports with one key, one wins
- Source: `bie` > Failed imports store nothing > Two imports with the same key
- Level: E2E, 10 rounds with a new user each
- Arrange: no boards or labels
- Act: send two imports of F with `race`
- Expect: one 201, and one 409 `CONFLICT` with exactly `key` `ALREADY_USED`. The user has one board with three cards, and the labels `Bug` and `Docs` once.
- Must fail when: the clash found by the database becomes a 500, or the loser leaves rows behind

### A45: a label that another request is creating is reused
- Source: `bie` > Imports adapt to label changes > Label created meanwhile
- Level: E2E
- Arrange: an open transaction has inserted the label `docs` (`name_key` `docs`) `BLUE` for the user. F has `Docs` `TEAL`.
- Act: start the import, wait until one session waits, commit the transaction
- Expect: 201. Card 7 carries `docs` `BLUE` with the inserted ID. The user has one label with that name.
- Must fail when: the clash fails the import with 409 or 500, or the import keeps its own unsaved label

### A46: a label that is being deleted is created again
- Source: `bie` > Imports adapt to label changes > Label deleted meanwhile
- Level: E2E
- Arrange: the user has `Bug` `BLUE`. An open transaction has deleted its row.
- Act: start the import of F, wait until one session waits, commit
- Expect: 201. The cards carry a `Bug` with a new ID and the color `RED`, and it is the user's only `Bug`.
- Must fail when: labels are read without a lock, so the links point to a missing row and the import fails

### A47: simultaneous imports with the same new labels both succeed
- Source: `bie` > Imports adapt to label changes > Two imports with the same new labels
- Level: E2E, 20 rounds with a new user each
- Arrange: two files with the keys `AAA` and `BBB` and the same 20 new labels, the second in reverse order
- Act: send both with `race`
- Expect: both are 201, and the user has each of the 20 labels once
- Must fail when: labels are inserted in file order, so the two imports deadlock and one is a 500

### A48: a label delete waits for the import that uses the label
- Source: `bie` > An import holds its labels until it ends > Label delete during an import; design > Storing an import (labels before the board)
- Level: E2E
- Arrange: the user has `Bug`. An open transaction has inserted a board with the key `CRD` for the user, so the import stops at its own board row.
- Act: start the import of F and wait until one session waits; start `DELETE` for `Bug` and wait until two wait; roll the open transaction back
- Expect: the import is 201, the delete is 204. Afterwards no card of the new board carries `Bug`, and `GET /api/v1/labels` doesn't list it.
- Must fail when: matched labels aren't locked: the delete finishes first and the import fails on the missing label

### A49: an import gives up on a locked label at the lock timeout
- Source: `bie` > An import holds its labels until it ends > Locked label
- Level: E2E (waits for the configured 5 seconds)
- Arrange: the user has `Bug`; `holdRowLock` on its row
- Act: import F
- Expect: while the lock is still held, the response is 500 `INTERNAL_ERROR`, and nothing is stored, so `Docs` doesn't exist either
- Must fail when: the label query has no lock timeout and waits until the lock is gone, or the new labels are committed on their own

### A50: a card update with the same label doesn't wait for an import
- Source: `bie` > An import holds its labels until it ends > Card update with the same label
- Level: E2E
- Arrange: like A48, plus another board with a card
- Act: start the import and wait until one session waits; attach `Bug` to the card of the other board; then roll back the open transaction
- Expect: the card update is 200 while the import still waits; the import ends with 201
- Must fail when: the import takes an exclusive lock on the labels

### A51: exportBoard is documented as a binary download
- Source: `bie` > Import and export operations in the API document > Export operation
- Level: E2E (OpenAPI document)
- Arrange: -
- Act: read the generated document
- Expect: `GET /api/v1/boards/{boardId}/export` has the operationId `exportBoard` and exactly the tag `Boards`. Its statuses are exactly 200, 401, 404 and 500, and 404 lists `NOT_FOUND`. The only content type of 200 is `application/json` with an inline schema of `type: string`, `format: binary`. No component schema has a property `formatVersion` or `exportedAt`, or a name that starts with `BoardFile`.
- Must fail when: springdoc derives the schema from the returned DTO

### A52: importBoard documents its statuses and codes
- Source: `bie` > Import and export operations in the API document > Import operation
- Level: E2E (OpenAPI document)
- Arrange: -
- Act: read the generated document
- Expect: `POST /api/v1/boards/import` has the operationId `importBoard` and exactly the tag `Boards`. Its statuses are exactly 201, 400, 401, 409, 413, 415, 422 and 500. 400 lists `VALIDATION_FAILED` and `MALFORMED_REQUEST`, 409 `CONFLICT`, 422 `INVALID_EXPORT_FILE`. The 201 schema is the one `getBoard` returns.
- Must fail when: the success status is 200, or a multipart operation isn't seen as one with a body (413 and 415 missing)

### A53: the import request is documented as form data
- Source: `bie` > Import and export operations in the API document > Import request schema
- Level: E2E (OpenAPI document)
- Arrange: -
- Act: read the request body of `importBoard`
- Expect: the only content type is `multipart/form-data`. The schema has exactly `file` (`type: string`, `format: binary`) and `key` (`type: string`). `required` is exactly `file`. Neither is `nullable`. The operation documents no query parameter.
- Must fail when: the servlet `Part` is documented as an object, `key` becomes a query parameter, or `key` is nullable

### A56: an oversized extra part or too many parts is 413
- Source: `bie` > Limits on extra parts > Oversized extra part, Too many parts; D15
- Level: E2E, parameterized
- Arrange: F with a part `note` of 5,242,881 bytes, the whole request below 5,308,416 bytes; F with 50 other parts of a few bytes
- Act: import
- Expect: 413 `PAYLOAD_TOO_LARGE` with a problem-details body each time, nothing is stored
- Must fail when: the parser's limit error for a part or for the number of parts becomes 400 or 500

### A57: combining marks don't make a check slow
- Source: `bie` > Checking an upload takes time in proportion to its size > all scenarios
- Level: E2E, parameterized
- Arrange: F padded to 5,242,880 bytes by one description of U+0301 in the first half and U+0316 in the second; the same with a description of only U+0F73; F with a `key` part of 5,000,000 bytes of U+0301 followed by U+0316
- Act: import, with a limit of 5 seconds
- Expect: 422 for the two files, 400 `VALIDATION_FAILED` with exactly `key` `TOO_LONG` `max` 5 for the key. Nothing is stored.
- Must fail when: text goes into the normalizer unsorted, or characters of class 0 that decompose into marks are left out of the sort

### A58: a chunked form to a public endpoint is 415
- Source: `bie` > Multipart is parsed only for the import > Chunked form to a public endpoint
- Level: E2E
- Arrange: a chunked `application/x-www-form-urlencoded` body of 5,000,000 bytes, no token
- Act: send it to `POST /api/v1/auth/login`
- Expect: 415 `UNSUPPORTED_MEDIA_TYPE` with a problem-details body. C49 checks that the body isn't parsed as a form.
- Must fail when: the claimed stream leads to a 400 or 500

### A59: a failed write logs no row values
- Source: `bie` > Rejected files are logged without their content > Failed write
- Level: E2E, with captured output
- Arrange: an open transaction has inserted a user with the email `zq9x@example.com`
- Act: register with the same email, wait until one session waits, commit
- Expect: the register request gets the usual conflict response. Neither `zq9x` nor `$2a$`, `$2b$` or `$2y$` is in the output.
- Must fail when: the driver puts the bound values of the failed batch into its message

### A60: a key taken while the import runs is a conflict
- Source: `bie` > Failed imports store nothing > Key taken while the import runs
- Level: E2E, parameterized: the board name of the file is `Roadmap`, and `constraint "x"`
- Arrange: an open transaction has inserted a board with the key `CRD` for the user. F has only new labels.
- Act: start the import, wait until one session waits, commit
- Expect: 409 `CONFLICT` with exactly `key` `ALREADY_USED`. The user has no labels and only the inserted board.
- Must fail when: the clash found by the database becomes a 500, the labels stay behind, or the constraint name is read from the board name

### A61: overlapping new labels in opposite order don't deadlock
- Source: `bie` > Imports adapt to label changes > Overlapping new labels in opposite order
- Level: E2E
- Arrange: an open transaction has inserted the label `m` for the user. Two files with the keys `AAA` and `BBB`, one with the new labels `a`, `m`, `z`, the other with `z`, `m`, `a`.
- Act: start both imports, wait until two sessions wait, roll back
- Expect: both are 201, and the user has each of the three labels once
- Must fail when: labels are inserted in file order, so each import holds a label the other one needs

## Component tests

### C01: an invalid file exception is 422 and one INFO entry
- Source: design > Public surface (`CommonExceptionHandler`); `bie` > Rejected files are logged without their content
- Level: unit (`:common`, standalone MockMvc with the real `CommonExceptionHandler` as advice and a test controller that throws)
- Unit under test: `CommonExceptionHandler`, `InvalidExportFileException`
- Technique: equivalence class
- Arrange: a controller that throws `InvalidExportFileException("board.columns[1].name", "TOO_LONG")`; `LogCapture` on the handler
- Act: call it
- Expect: 422 problem body with `INVALID_EXPORT_FILE` and empty `fieldErrors`, without the path and the rule. Exactly one log event, at INFO, whose formatted message contains both, without a stack trace.
- Must fail when: the exception falls through to the 500 handler, or path and rule are sent as a field error

### C02: multipart errors are split into 400 and 413
- Source: design > Public surface (`CommonExceptionHandler`)
- Level: unit (like C01)
- Unit under test: `CommonExceptionHandler`
- Technique: decision table
- Arrange: controllers that throw `MultipartException("broken")` and `MaxUploadSizeExceededException(5_242_880)`, which is a subclass of the first
- Act: call them
- Expect: 400 `MALFORMED_REQUEST` and 413 `PAYLOAD_TOO_LARGE`, both with empty `fieldErrors`, and no ERROR event
- Must fail when: the handler for `MultipartException` also catches the size error and answers 400

### C03: only a form data POST to a configured path is multipart
- Source: design > Public surface (`PathMultipartResolver`); `bie` > Multipart is parsed only for the import
- Level: unit
- Unit under test: `PathMultipartResolver.isMultipart`
- Technique: decision table
- Arrange: `PathMultipartResolver(setOf("/api/v1/boards/import"))`
- Act: `isMultipart` with `MockHttpServletRequest`s
- Expect: true for `POST` with `multipart/form-data; boundary=x` and with `Multipart/Form-Data` to the path, also behind a context path. False for `PUT`, for `/api/v1/boards`, `/api/v1/boards/import/` and `/api/v1/boards/import/x`, for `application/json`, for `multipart/mixed`, without a content type, and for every request when the set is empty.
- Must fail when: paths are compared by prefix, or the media type with a plain case-sensitive string comparison

### C04: a class named in @Operation's request body is a request DTO
- Source: design > Public surface (`CardiganOpenApiCustomizer`)
- Level: unit
- Unit under test: `CardiganOpenApiCustomizer`
- Technique: equivalence class
- Arrange: in `CardiganOpenApiCustomizerUnitTest`, an endpoint without a `@RequestBody` parameter whose `@Operation(requestBody = ...)` has `multipart/form-data` content with `schema.implementation` of a class with one `@Required` and one optional property. Both are nullable in the incoming document.
- Act: customize the document
- Expect: only the `@Required` property is in `required`, none is nullable, and the operation documents 400, 413 and 415
- Must fail when: the class is skipped or handled as a response, where nullable Kotlin properties stay nullable

### C05: settings that no response shows
- Source: design > Configuration; `bie` > Parts of an import request ("SHALL NOT be written to disk"), Time limit for the database work ("30 seconds each by default")
- Level: E2E context (`:app`)
- Unit under test: `application.yaml`
- Technique: boundary
- Arrange: the running app
- Act: read the `MultipartConfigElement` bean and the environment
- Expect: the bean's `fileSizeThreshold` is not below its `maxRequestSize` of 5,308,416. `cardigan.board.import-timeout-seconds` and `export-timeout-seconds` are 30. `spring.jpa.properties.hibernate.jdbc.batch_size` is 100.
- Must fail when: the threshold keeps its default of 0 and every upload is written to a temporary file, or a setting is missing or misspelled

### C06: the app has exactly the path-limited resolver and no form filter
- Source: design > Public surface (resolver bean name), Scaffold without breaking existing tests; D12
- Level: E2E context (`RequestSizeLimitE2eTest`, replaces the existing test)
- Unit under test: bean setup
- Technique: equivalence class
- Arrange: the running app
- Act: look up beans
- Expect: no `FormContentFilter`. Exactly one `MultipartResolver`, named `multipartResolver`, of the type `PathMultipartResolver`.
- Must fail when: Spring Boot's own resolver comes back and parses multipart on every path

### C07: a valid file becomes a normalized BoardImport
- Source: design > Public surface (`BoardImport`), Reading the file; shared `text-length` > Text is normalized before validation; shared `domain-label` > Label names are unique per user ignoring case
- Level: unit
- Unit under test: `BoardFileReader.read`
- Technique: equivalence class, break vector: unicode
- Arrange: a file with the board name `"  Roadmap "`, the key `" crd "`, the labels `" Straße "` and `Cafe\u0301`, a column name surrounded by U+3000, a card with the title `"\tFix\u00a0"`, the description `"\r\na\r\nb\rc "` and the labels `STRASSE`, `straße` and `caf\u00e9`, and a card with a whitespace-only description
- Act: `read(bytes, null)`
- Expect: equals a `BoardImport` written out by hand: `Roadmap`, `CRD`, the labels `Straße` and `Café` (composed), trimmed names and title, the descriptions `a\nb\nc` and `""`, and the first card's `labelKeys` exactly the two `nameKey`s of the labels
- Must fail when: a value is checked normalized but returned raw, or card labels are matched by lowercase or by the raw text

### C08: the key argument replaces the file's key completely
- Source: design > Reading the file (`board.key` is untyped); `bie` > Key part rules; shared `board-export-format` > Imported board key and clashes
- Level: unit
- Unit under test: `BoardFileReader.read`
- Technique: decision table
- Arrange: F with `board.key` missing, `null`, `12`, `"C1"`, `{"a":[1]}`, `"crd"`
- Act: read each with the key `CRDB` and with `null`
- Expect: with `CRDB` all six work and give `CRDB`. With `null`, `"crd"` gives `CRD`; `12` and the object fail with `WRONG_TYPE`, `"C1"` with `INVALID_FORMAT`, and the missing and the `null` key with `REQUIRED`, all at `board.key`.
- Must fail when: a number is turned into a string, or an object in an ignored key fails the parser

### C09: bytes that aren't JSON are NOT_JSON
- Source: design > Reading the file (`rule`, `path` `$`, "Everything the parser refuses"); `bie` > Unusual but readable files > Too deep nesting; shared `board-export-format` > Unreadable or unsupported files > Not JSON
- Level: unit, parameterized
- Unit under test: `BoardFileReader.read`
- Technique: equivalence class
- Arrange: no bytes; only spaces; PNG bytes; F cut in half; F with a trailing comma in an array; F with a `//` comment; F with single quotes; F with the raw byte `0xFF` inside a title; F with 100,000 nested arrays in an unknown field of a card and in `exportedAt`
- Act: read
- Expect: `InvalidExportFileException` with the rule `NOT_JSON`; the path is `$` for the first three
- Must fail when: a parser exception escapes (500), the limit error of a skipped field is handled apart from syntax errors, or lenient parser features are on

### C10: a value of another JSON type is WRONG_TYPE at its path
- Source: design > Reading the file; `bie` > Strict reading of the file; shared `board-export-format` > Missing and wrong-typed values in the file
- Level: unit, parameterized
- Unit under test: `BoardFileReader.read`
- Technique: equivalence class
- Arrange: F with one change each: root `[]`; root `"cardigan.board"`; `format` `1`; `formatVersion` `1.0`, `1e0`, `"1"`, `true`; `board` `[]` and `""`; `board.name` `5`; `board.labels` `{}` and `""`; `board.labels[1]` `"Bug"`; `board.labels[0].color` `3`; `board.columns` `{}`; `board.columns[1].cards` `"x"`; `board.columns[0].cards[1].number` `7.0`, `"7"`, `true`; `...cards[1].title` `false`; `...cards[1].description` `123`; `...cards[1].labels` `"Bug"`; `board.columns[1].cards[0].labels[1]` `7`
- Act: read
- Expect: `WRONG_TYPE` with the changed element's path, `$` for the root
- Must fail when: the mapper coerces scalars or empty strings, wraps single values into arrays, accepts `1.0` as an integer, or loses the array index

### C11: missing and null values are REQUIRED at their path
- Source: design > Reading the file; D13; `bie` > Strict reading of the file; shared `board-export-format` > Missing and wrong-typed values in the file
- Level: unit, parameterized
- Unit under test: `BoardFileReader.read`
- Technique: equivalence class
- Arrange: F with one field removed: `format`, `formatVersion`, `board`, `board.name`, `board.labels`, `board.columns`, a label's `name` and `color`, a column's `name` and `cards`, a card's `number`, `title` and `labels`. F with `null` for each of these, for `description`, as an entry of `board.labels`, `columns`, `cards` and a card's `labels`, and as the whole file.
- Act: read
- Expect: `REQUIRED` at the path of the removed field or the `null`, with `[index]` for an entry and `$` for the whole file
- Must fail when: a missing list is read as empty, a missing number as 0, `null` for `description` as `""`, a `null` entry is skipped, or `null` is logged as `WRONG_TYPE`

### C12: only the exact format and version are supported
- Source: design > Reading the file (`UNSUPPORTED_FORMAT`, `UNSUPPORTED_VERSION`); shared `board-export-format` > Unreadable or unsupported files
- Level: unit, parameterized
- Unit under test: `BoardFileReader.read`
- Technique: boundary, break vector: numeric overflow
- Arrange: `format` `Cardigan.board`, `cardigan.card`; `formatVersion` 0, 2, -1, 4294967297
- Act: read
- Expect: `UNSUPPORTED_FORMAT` at `format`; `UNSUPPORTED_VERSION` at `formatVersion`
- Must fail when: the format is compared ignoring case, or the version is cut to 32 bits (4294967297 becomes 1)

### C13: every text has its length limits, counted in code points
- Source: design > Public surface (length constants); shared `domain-board` > Board name, `domain-column` > Column name, `domain-card` > Card title, Card description, `domain-label` > Label name; shared `text-length` > Length is counted in Unicode code points
- Level: unit, parameterized over board name 100, column name 30, card title 200, description 10,000, label name 30
- Unit under test: `BoardFileReader.read`
- Technique: boundary, break vector: emoji
- Arrange: the text as exactly max `😀` surrounded by spaces, as max + 1 letters, and (except for the description) as whitespace only
- Act: read
- Expect: max is accepted. Max + 1 is `TOO_LONG` at the path of that text. Whitespace only is `REQUIRED` there.
- Must fail when: UTF-16 units are counted, two limits are mixed up, or the length is checked before trimming

### C14: forbidden characters are found, also when escaped
- Source: shared `text-length` > Invalid characters are rejected; shared `domain-card` > Card description
- Level: unit, parameterized
- Unit under test: `BoardFileReader.read`
- Technique: decision table
- Arrange: JSON escapes inside the text: `a\tb` and `a\nb` in the board name, column name, title and label name; `\u0000` and a lone `\ud83d` in the title and the description; `a\tb\nc` in the description
- Act: read
- Expect: `INVALID_CHARACTER` at the path of the text, except for the last one, which is accepted
- Must fail when: the description is checked as a single line, a name as multi-line, or the description isn't checked at all

### C15: colors are exact palette names
- Source: design > Reading the file (`FieldErrorCode` names); shared `domain-label` > Label color is a palette name; `labels` > Colors are validated as palette names
- Level: unit, parameterized
- Unit under test: `BoardFileReader.read`
- Technique: equivalence class
- Arrange: all 20 names; `MAGENTA`, `Teal`, `" TEAL "`, `#FF0000`
- Act: read
- Expect: the 20 names give their `LabelColor`; the others are `INVALID_VALUE` at `board.labels[0].color`
- Must fail when: the color is trimmed or compared ignoring case, or an unknown one becomes a parser error

### C16: card numbers go from 1 to 1,000,000,000
- Source: shared `board-export-format` > Card numbers in the file; design > Reading the file (numbers are `BigInteger`)
- Level: unit, parameterized
- Unit under test: `BoardFileReader.read`
- Technique: boundary, break vector: numeric overflow
- Arrange: 1 and 1,000,000,000; 0, -1, 1,000,000,001, 4,294,967,297 and 9,007,199,254,740,993; a number of 2,000 digits
- Act: read
- Expect: the first two are accepted. The next five are `OUT_OF_RANGE` at the card's `number`. The last throws `InvalidExportFileException` (path and rule not asserted).
- Must fail when: the number is cut to 32 bits (both large ones become 1), or the parser's limit for long numbers escapes as another exception

### C17: a number is unique in the whole file
- Source: shared `board-export-format` > Card numbers in the file > Duplicate number; design > Reading the file
- Level: unit
- Unit under test: `BoardFileReader.read`
- Technique: break vector: duplicates
- Arrange: F with the number 3 also on the card in the second column
- Act: read
- Expect: `DUPLICATE_NUMBER` at `board.columns[1].cards[0].number`
- Must fail when: uniqueness is checked per column

### C18: label names are matched by case folding
- Source: shared `board-export-format` > Card labels must be declared in the file; design > Reading the file
- Level: unit, parameterized
- Unit under test: `BoardFileReader.read`
- Technique: equivalence class, break vector: case folding
- Arrange: the declared labels `Straße` and `STRASSE`; a card label `Urgent` as the second entry of a card, not declared; a card label `""`
- Act: read
- Expect: the first is `DUPLICATE_LABEL` at a path that starts with `board.labels[1]`. The second is `UNDECLARED_LABEL` at `board.columns[1].cards[0].labels[1]`. The third throws `InvalidExportFileException`.
- Must fail when: names are compared in lowercase only, or undeclared names are dropped silently

### C19: item limits name their array
- Source: shared `board-export-format` > Import item limits; `bie` > Limit on card-label links; design > Reading the file
- Level: unit, parameterized
- Unit under test: `BoardFileReader.read`
- Technique: boundary
- Arrange: 201 columns; two columns with 10,000 and 10,001 cards; 501 labels; 10,001 links over two columns
- Act: read
- Expect: `TOO_MANY_COLUMNS` at `board.columns`, `TOO_MANY_CARDS` at `board.columns`, `TOO_MANY_LABELS` at `board.labels`, `TOO_MANY_CARD_LABELS` at `board.columns`. A30 covers the limits themselves.
- Must fail when: cards or links are counted per column

### C20: paths count from zero through both levels
- Source: design > Reading the file (`path`)
- Level: unit
- Unit under test: `BoardFileReader.read`
- Technique: boundary
- Arrange: a file with three columns, where the last card of the last column (index 11 of 12 cards) has an empty title
- Act: read
- Expect: `REQUIRED` at `board.columns[2].cards[11].title`
- Must fail when: the card index runs on over all columns

### C21: the first violation in the check order is reported
- Source: design > Reading the file ("Order of the checks")
- Level: unit, parameterized
- Unit under test: `BoardFileReader.read`
- Technique: decision table
- Arrange: files with two violations each: a wrong type in the last card and a wrong `format`; a wrong `format` and version 2; version 2 and 501 labels; 201 columns and 501 labels; 501 labels and an empty board name; an empty board name and the key `C1`; the key `C1` and the color `MAGENTA` (no `key` argument); the color `MAGENTA` and an empty name of the first column; an empty title in the first column and an empty name of the second column
- Act: read
- Expect: the path and rule of the first one of each pair
- Must fail when: version-specific content is checked before the version, or violations are collected and sorted

### C22: exactly one JSON value
- Source: `bie` > Strict reading of the file > Content after the JSON; design > Reading the file ("fail on trailing tokens")
- Level: unit, parameterized
- Unit under test: `BoardFileReader.read`
- Technique: equivalence class
- Arrange: F followed by spaces and line breaks; F followed by `{}`, by `null`, by `]`
- Act: read
- Expect: the first is accepted, the others throw `InvalidExportFileException`
- Must fail when: the reader stops after the first value, or rejects a final line break

### C23: ignored fields may hold anything
- Source: design > Reading the file ("Unknown fields and the ignored timestamps are skipped"); shared `board-export-format` > Missing and wrong-typed values in the file
- Level: unit
- Unit under test: `BoardFileReader.read`
- Technique: equivalence class
- Arrange: F with `exportedAt` `{"a":[1,null]}`, a card's `createdAt` `[]` and `updatedAt` `null`, and unknown fields with objects and arrays on the root, the board, a label, a column and a card (there also `id` and `position`)
- Act: read
- Expect: equals the result for F
- Must fail when: timestamps are declared in the reader's classes, or unknown fields fail on one level

### C24: the file lists each used label once, in code point order
- Source: design > Export; shared `board-export-format` > Export file contains the complete board; shared `api-conventions` > Label list order
- Level: unit
- Unit under test: `BoardExport.toBoardFileDto`
- Technique: break vector: ordering, unicode
- Arrange: a `BoardWithColumns` with two columns and the cards of both columns mixed; the labels `Zebra`, `Äpfel`, `apple`, `😀` and `ｚ`, where `Zebra` is on two cards
- Act: map
- Expect: `board.labels` is `apple`, `Zebra`, `Äpfel`, `ｚ`, `😀`, each once. Every column has its own cards in position order.
- Must fail when: labels are sorted by UTF-16 units or a locale, or not made distinct over cards

### C25: the file name uses UTC, whatever the server's time zone
- Source: shared `board-export-format` > Export download ("UTC date part of `exportedAt`"); design > Public surface (`toFileName`)
- Level: unit, parameterized: default time zone `Pacific/Auckland` and `America/Los_Angeles`, restored afterwards
- Unit under test: `BoardExport.toFileName`
- Technique: break vector: time zones, midnight, year boundary
- Arrange: a board `CRD` with `exportedAt` `2026-12-31T23:59:59.999Z`, and one with `2027-01-01T00:00:00Z`
- Act: `toFileName()`
- Expect: `CRD-2026-12-31.json` and `CRD-2027-01-01.json`
- Must fail when: the date is taken in the system's default zone, or with the week-based year

### C26: the request mapper takes the first parts and reads UTF-8
- Source: design > Public surface (`toImportBoardRequest`); `bie` > Parts of an import request
- Level: unit
- Unit under test: `HttpServletRequest.toImportBoardRequest`
- Technique: equivalence class, break vector: unicode
- Arrange: `MockHttpServletRequest`s with `MockPart`s: no parts at all, but the query parameter `key=ZZZ`; two `file` and two `key` parts (`AAA`, `BBB`); a `key` part with the UTF-8 bytes of `ÄBCDE`, with the content type `text/plain; charset=ISO-8859-1` and with none
- Act: map
- Expect: `file` and `key` are `null` in the first case. The second has the first of each. The third gives `ÄBCDE` both times.
- Must fail when: `key` comes from the parameters, or the part is decoded as ISO-8859-1, which would turn `INVALID_FORMAT` into `TOO_LONG`

### C27: file is required, key is optional but checked when present
- Source: `bie` > Request parts are checked before the file content, Key part rules; `boards` > Key validation codes
- Level: unit, parameterized
- Unit under test: `ImportBoardRequest` with `plainRequestValidator`
- Technique: decision table
- Arrange: `file` a `MockPart` or `null`; `key` `null`, `" crd "`, `""`, `"\u3000"`, `"C"`, `"ABCDEF"`, `"C1"`, `"C\tD"`
- Act: validate
- Expect: a file with the keys `null` and `" crd "` is valid. The other keys give exactly one error for `key`: `REQUIRED`, `REQUIRED`, `TOO_SHORT` `min` 2, `TOO_LONG` `max` 5, `INVALID_FORMAT`, `INVALID_FORMAT`. No file and the key `null` gives exactly `file` `REQUIRED`.
- Must fail when: a missing key is `REQUIRED`, or a blank one passes

### C28: an import stores exactly what it returns
- Source: design > Storing an import; shared `board-export-format` > Imported board structure, Imported data gets new identity and times
- Level: unit
- Unit under test: `BoardImportService.importBoard`
- Technique: equivalence class
- Arrange: fakes; a `BoardImport` with two columns of the same name, an empty column, cards whose numbers don't follow their order, and a card with three labels declared as `frontend`, `Bug`, `api`
- Act: import
- Expect: the returned board, columns and cards equal those in the fakes. The board belongs to the owner. Column positions are 0, 1, 2 and card positions start at 0 in each column, in file order. Numbers, titles and descriptions are those of the file. The card's labels come as `api`, `Bug`, `frontend`. All IDs are different.
- Must fail when: cards are assigned to columns by name, or positions run on over the columns

### C29: a key the owner already uses stores nothing
- Source: design > Storing an import, step 2; shared `domain-board` > Board key is unique among a user's existing boards
- Level: unit
- Unit under test: `BoardImportService.importBoard`
- Technique: break vector: ownership
- Arrange: the owner and another user each have a board: the owner `CRD`, the other user `AAA`
- Act: the owner imports with `CRD`, then with `AAA`
- Expect: `BoardKeyAlreadyUsedException` with no label, column or card in the fakes; then success
- Must fail when: the key is checked after the labels were stored, or for all users

### C30: only the owner's labels are matched, and every other file label is created
- Source: shared `board-export-format` > Labels are reused by name on import; `bie` > Imports adapt to label changes
- Level: unit
- Unit under test: `BoardImportService.importBoard`
- Technique: break vector: ownership, case folding
- Arrange: the owner has `STRASSE` `BLUE`, another user has `Docs`. The file declares `Straße` `RED`, `Docs` `TEAL` and `Unused` `LIME`, which no card carries.
- Act: import
- Expect: the owner has `STRASSE` `BLUE` (unchanged), `Docs` `TEAL` and `Unused` `LIME`. The cards carry the owner's labels. The other user's label is unchanged.
- Must fail when: another user's label is attached, or labels without cards are dropped

### C31: the clock is read once
- Source: `bie` > Import endpoint > One time for everything; design > Storing an import, step 1
- Level: unit
- Unit under test: `BoardImportService.importBoard`
- Technique: break vector: time
- Arrange: `TickingClock`, fakes, a file with two columns, three cards and two new labels
- Act: import
- Expect: all `createdAt` and `updatedAt` of the board, columns, cards and labels are one single instant
- Must fail when: each entity or each step reads the clock

### C32: the board's counter is the highest number in the file
- Source: design > Storing an import, step 4
- Level: unit, parameterized: the numbers 109, 3, 7 over two columns; a column without cards; no columns
- Unit under test: `BoardImportService.importBoard`
- Technique: boundary
- Arrange: fakes
- Act: import
- Expect: `lastCardNumber` is 109, 0 and 0 in the stored and in the returned board
- Must fail when: the maximum is taken from the last column only, or an empty file throws

### C33: export returns the owner's board with the current time
- Source: design > Public surface (`BoardExportService`), Export
- Level: unit
- Unit under test: `BoardExportService.export`
- Technique: break vector: ownership
- Arrange: fakes and a `BoardService`; a board with a card; the clock one minute after its creation
- Act: export as the owner, as another user, and with an unknown ID
- Expect: `exportedAt` is the clock's time and `content` equals `BoardService.get`. The other two throw `BoardNotFoundException`.
- Must fail when: `exportedAt` is the board's `updatedAt`

### C34: insertAll stores every column and card across its batches
- Source: design > Public surface (`insertAll`), Storing an import ("flushes and clears the persistence context every 1,000 cards")
- Level: persistence with `spring.jpa.properties.hibernate.jdbc.batch_size=100`, parameterized: 1,000, 1,001 and 2,001 cards
- Unit under test: `JpaColumnRepository.insertAll`, `JpaCardRepository.insertAll`
- Technique: boundary
- Arrange: in one transaction, a board saved just before and two labels that all cards share
- Act: insert three columns, then the cards, where every card carries one or both labels; flush, clear, read back
- Expect: board, columns and cards read back equal, including their labels and timestamps
- Must fail when: the last batch isn't written, labels are detached after the first clear and the second batch fails, or the board is lost because the context is cleared before it was flushed

### C35: labels are found by name key for their owner only
- Source: design > Public surface (`lockAllByNameKeysAndOwnerId`)
- Level: persistence
- Unit under test: `JpaLabelRepository.lockAllByNameKeysAndOwnerId`
- Technique: equivalence class
- Arrange: the owner has `Straße`, `Bug` and `api`; another owner has `Docs`
- Act: look up the keys `strasse`, `bug`, `docs` and `none`
- Expect: exactly the owner's `Straße` and `Bug`, with their stored names and colors
- Must fail when: the query compares names instead of keys, or ignores the owner

### C36: labels with a used name are skipped and the transaction goes on
- Source: design > Public surface (`insertAllUnlessNameUsed`), Storing an import (unique violation would abort the transaction)
- Level: persistence
- Unit under test: `JpaLabelRepository.insertAllUnlessNameUsed`
- Technique: break vector: duplicates, unicode
- Arrange: the owner has `bug` `BLUE`; another owner has `Docs`
- Act: insert `Bug` `RED`, `Docs` `TEAL` and `a'b,"{}\ 😀` `LIME` for the owner, then look up all keys in the same transaction
- Expect: no exception. `bug` is unchanged. The two others read back equal to what was passed in, including ID, name key, color and timestamps in milliseconds.
- Must fail when: the insert raises a unique violation, the conflict overwrites the color, or array values are built by joining strings

### C37: empty input does nothing
- Source: design > Public surface ("All four do nothing for empty input")
- Level: persistence
- Unit under test: the two `insertAll`, `lockAllByNameKeysAndOwnerId`, `insertAllUnlessNameUsed`
- Technique: boundary
- Arrange: one stored label; Hibernate statistics on, as in `JpaCardRepositoryTest`
- Act: call each with an empty collection
- Expect: no exception, an empty list from the lookup, and 0 prepared statements
- Must fail when: an empty `IN ()` or `unnest` is sent

### C38: a failure at any write rolls back the whole import
- Source: `bie` > Failed imports store nothing > Failure after part of the cards, and the requirement text ("at whatever point it failed")
- Level: module integration, parameterized: the board save fails; the column `insertAll` fails; the card `insertAll` fails after 2 of 3 cards were stored
- Unit under test: `BoardImportService.importBoard`
- Technique: break vector: a collaborator fails
- Arrange: the user has one board and the label `Bug`; F with the key `NEW`
- Act: import
- Expect: the adapter's exception comes out. The old board and the label are unchanged, and the row counts of all five tables are as before.
- Must fail when: labels or cards are committed in transactions of their own

### C39: an import ends as if a label change came first
- Source: `bie` > Imports adapt to label changes; design > Storing an import, step 3
- Level: module integration, parameterized
- Unit under test: `BoardImportService.importBoard`
- Technique: state transition
- Arrange: F with `Bug` `RED`. Cases:
  - an open transaction renames the user's `Bug` `BLUE` to `Defect`, then commits
  - an open transaction renames the user's `Old` `BLUE` to `Bug`, then commits
  - an open transaction recolors the user's `Bug` from `BLUE` to `LIME`, then commits
  - an open transaction creates `Bug` `BLUE`, then rolls back
  - without waiting: `Bug` `BLUE` is created and committed right after the import's first lookup, and deleted and committed right after the import's insert was skipped
- Act: import; in the first four cases end the other transaction once the import waits
- Expect: the import succeeds. Its cards carry: a new `Bug` `RED` next to the untouched `Defect`; the renamed label with its old ID and `BLUE`; `Bug` `LIME`, also in the returned board; a new `Bug` `RED`; a new `Bug` `RED`. The user has one label named `Bug` each time.
- Must fail when: the label read before the wait is used (old name or color), or the lookup runs only a fixed two times

### C40: every wait of an import is bounded
- Source: `bie` > An import holds its labels until it ends ("Waits of the import ... SHALL be bounded"); design > Storing an import ("The lock timeout is set before the first wait")
- Level: module integration with a lock timeout of 300 ms, parameterized
- Unit under test: `BoardImportService.importBoard`
- Technique: break vector: a collaborator never answers
- Arrange: an open transaction has created, without a commit, the label `Docs`; or a board with the key `CRD`, while the file has no labels at all
- Act: import on another thread, `get` with 5 seconds
- Expect: the import fails while the other transaction is still open. After its rollback, the row counts are as before.
- Must fail when: the lock timeout is only set by the label lock query, so an import without labels, or with only new ones, waits without a limit

### C41: a rename or recolor waits until the import has ended
- Source: `bie` > An import holds its labels until it ends
- Level: module integration with a lock timeout of 5 s, parameterized: rename to `Defect`, recolor to `LIME`
- Unit under test: `BoardImportService.importBoard` with `LabelService.update`
- Technique: state transition
- Arrange: the user has `Bug`; a paused import of F
- Act: start the label update, wait until it waits for a lock, release the import
- Expect: both succeed. The import's returned board shows the old name and color, and the stored cards carry the same label ID with the new ones.
- Must fail when: the lock ends before the cards are written, because the labels are resolved in a transaction of their own

### C42: shared label users don't block each other
- Source: `bie` > An import holds its labels until it ends ("SHALL NOT wait for each other")
- Level: module integration, parameterized
- Unit under test: `BoardImportService.importBoard`
- Technique: decision table
- Arrange: the user has `Bug` and `Docs`. Either a paused import of F with the key `AAA`, or `holdLabelLock(Bug, "SHARE")`, the lock of a card update.
- Act: import F with the key `BBB`, `get` with 3 seconds
- Expect: it succeeds while the first one is still paused or holds its lock
- Must fail when: the lookup uses `FOR UPDATE`

### C43: an import is cut off at its time limit
- Source: `bie` > Time limit for the database work > Import over the limit
- Level: module integration with `cardigan.board.import-timeout-seconds=1` and a lock timeout of 20 s
- Unit under test: `BoardImportService.importBoard`
- Technique: break vector: time
- Arrange: the user has `Bug`; `holdLabelLock(Bug, "UPDATE")`
- Act: import F on another thread, `get` with 10 seconds
- Expect: it fails while the lock is still held, and the row counts are as before
- Must fail when: no transaction timeout is set, or the configured value isn't read (the default of 30 applies)

### C44: an export is cut off at its time limit
- Source: `bie` > Time limit for the database work > Export over the limit
- Level: module integration with `cardigan.board.export-timeout-seconds=1`
- Unit under test: `BoardExportService.export`
- Technique: break vector: time
- Arrange: a board with a card; an open transaction holds `LOCK TABLE board_service.cards IN ACCESS EXCLUSIVE MODE`
- Act: export on another thread, `get` with 10 seconds
- Expect: it fails while the table is still locked. After the release, an export works.
- Must fail when: the limit is only on the import, or is lost because the inner board read uses its own settings

### C45: the export is one snapshot
- Source: `bie` > Export reads one snapshot > Card created during the export
- Level: module integration
- Unit under test: `BoardExportService.export`
- Technique: break vector: ordering
- Arrange: a board with a labeled card. `failingColumns.afterFindAllByBoard` creates, once and on another thread, a column and a card with a new label, and waits until they are committed.
- Act: export
- Expect: the hook ran. The content has the old columns, only the old card, and the old `updatedAt`. A second export has the new card.
- Must fail when: the export opens its own transaction with the default isolation, which the inner board read then joins

### C46: the number of statements doesn't grow with every card
- Source: design > Goals, Storing an import; D10
- Level: module integration with `spring.jpa.properties.hibernate.jdbc.batch_size=100`
- Unit under test: `BoardImportService.importBoard`
- Technique: boundary
- Arrange: a file with 1,000 cards in two columns, each with one of two labels; Hibernate statistics on
- Act: import
- Expect: fewer than 100 prepared statements (20 batches for cards and links, plus a small fixed number)
- Must fail when: cards are saved one by one with a label query each, or `merge` selects every row before its insert

### C47: the last of two equal fields replaces the first completely
- Source: `bie` > Unusual but readable files ("the last one SHALL count"); D14
- Level: unit, parameterized
- Unit under test: `BoardFileReader.read`
- Technique: break vector: duplicates
- Arrange: F with a second `columns` field after the first, holding one column with one card; F with `"formatVersion": 2` followed by `"formatVersion": 1`; F with `"formatVersion": 1` followed by `"formatVersion": 2`
- Act: read
- Expect: the first has only the second field's column and card. The second is accepted. The third is `UNSUPPORTED_VERSION` at `formatVersion`.
- Must fail when: the entries of both arrays are merged, or a value is checked while it is read instead of at the end

### C48: text with combining marks is normalized in linear time
- Source: `bie` > Checking an upload takes time in proportion to its size; design > Reading the file (sort of combining marks)
- Level: unit, parameterized
- Unit under test: `BoardFileReader.read`, `normalizeBoardKey`
- Technique: break vector: unicode, equivalence class
- Arrange: 1,000,000 times U+0301 followed by 1,000,000 times U+0316, and 1,500,000 times U+0F73, each as a description and as a raw key; short titles that mix letters, marks of several classes, precomposed letters, U+0344, U+0F73, U+0F75 and U+0F81
- Act: read, or normalize the key
- Expect: the long descriptions are `TOO_LONG` at their path, and each long case ends within 2 seconds. The title of every short case equals `normalizeText` of the same text.
- Must fail when: the sort is missing, skips U+0F73, or changes the order of marks with the same class

### C49: the size filter claims the body on every path but the import
- Source: design > Public surface (`RequestSizeLimitFilter`); `bie` > Multipart is parsed only for the import > Chunked form to a public endpoint
- Level: unit
- Unit under test: `RequestSizeLimitFilter`
- Technique: decision table
- Arrange: `multipartPaths` with `/api/v1/boards/import`; a request that records calls of `getInputStream`
- Act: filter a request to `/api/v1/auth/login` and one to `/api/v1/boards/import`
- Expect: when the chain is called, the container's stream was requested for the first path and not for the second
- Must fail when: Tomcat can still parse a form on other paths, or the import's parts can't be parsed because the stream is taken

### C50: entries past the item limits are skipped
- Source: design > Reading the file, step 1; D14
- Level: unit, parameterized
- Unit under test: `BoardFileReader.read`
- Technique: boundary, break vector: huge input
- Arrange: 1,500,000 empty objects in `columns`, in the `cards` of one column, and in `labels`; 20,001 valid cards followed by the entry `5`, and the same with 201 columns and 501 labels; F with a first `columns` field of 201 columns before its own; F with a deeply filled array as `board.key`, read with a key
- Act: read
- Expect: `TOO_MANY_COLUMNS`, `TOO_MANY_CARDS` and `TOO_MANY_LABELS` for the first six. The last two are accepted.
- Must fail when: entries past the limit are still turned into objects, so the wrong type after it is reported, or a replaced field uses up the limit

### C51: a create waits for the import that stores the same name or key
- Source: `bie` > Creating a label or board that a running import is storing > both scenarios
- Level: module integration with a lock timeout of 300 ms, parameterized: `LabelService.create` with `docs`, `BoardService.create` with `CRD`; the import succeeds or fails
- Unit under test: `BoardImportService.importBoard` with `LabelService.create` and `BoardService.create`
- Technique: state transition
- Arrange: a paused import of F with the key `CRD` and the new label `Docs`
- Act: start the create, wait until it waits for a lock, keep the import paused for another 600 ms, then release it or let it throw
- Expect: the create is still waiting after the 600 ms. When the import succeeds, it fails with `LabelNameAlreadyUsedException` or `BoardKeyAlreadyUsedException`. When the import fails, it succeeds.
- Must fail when: the create gives up at the lock timeout, or labels are committed before the import ends
