# board-import-export Specification

## Purpose

Defines the backend's two endpoints for downloading a board as an export file and recreating a board from one, with the check order, limits, concurrency, logging and API document details that go beyond the shared spec `board-export-format`.

## Requirements

### Requirement: Export endpoint
`GET /api/v1/boards/{boardId}/export` SHALL return the export file of a board the authenticated user owns, as shared `board-export-format` defines it. The export SHALL NOT change the board or any other stored data.

#### Scenario: Board exported
- **WHEN** a user exports their board `Roadmap` with the key `CRD`, two columns, cards and labels on 4 November 2026 UTC
- **THEN** the response is 200 with the content type `application/json`, a `Content-Disposition` of type `attachment` with the file name `CRD-2026-11-04.json`, and the file as body

#### Scenario: Exact fields and order
- **WHEN** a board with several columns, cards and labels is exported
- **THEN** the body has exactly the fields that `board-export-format` ("Exact fields") lists, columns and cards are in position order, and all label lists are in label list order

#### Scenario: Empty board
- **WHEN** a user exports a board whose columns were all deleted
- **THEN** the response is 200 and the file has `labels` `[]` and `columns` `[]`

#### Scenario: Date around midnight
- **WHEN** a board is exported at `2026-11-04T23:59:59.999Z` and again one millisecond later
- **THEN** the file names contain `2026-11-04` and `2026-11-05`, and each matches the date part of its file's `exportedAt`

#### Scenario: Nothing changes
- **WHEN** a user exports a board one minute after its last change
- **THEN** the board's `updatedAt` is unchanged

### Requirement: Only the owner can export a board
An export for a `boardId` that names another user's board, names no board, or is not a UUID in the canonical 8-4-4-4-12 form SHALL produce the same 404 `NOT_FOUND`. A request without a valid access token SHALL produce 401 `UNAUTHENTICATED`.

#### Scenario: Another user's board
- **WHEN** user B exports the ID of user A's board
- **THEN** the response is 404 `NOT_FOUND`, identical to the response for an ID that never existed

#### Scenario: Malformed board ID
- **WHEN** a user calls `GET /api/v1/boards/abc/export`
- **THEN** the response is 404 `NOT_FOUND`

#### Scenario: No token
- **WHEN** a client exports a board without a token
- **THEN** the response is 401 `UNAUTHENTICATED`

### Requirement: Export reads one snapshot
The board, its columns, its cards and their labels in an export file SHALL come from one consistent state of the database.

#### Scenario: Card created during the export
- **WHEN** a card is created after the export has read the board row and before it reads the cards
- **THEN** the file does not contain the new card

### Requirement: Import endpoint
`POST /api/v1/boards/import` SHALL create a board for the authenticated user from an export file, as shared `board-export-format` defines it, and SHALL return 201 with the full board in the representation of `boards`. `GET /api/v1/boards/{boardId}` right after the import SHALL return the same body.

#### Scenario: Board imported
- **WHEN** a user uploads a valid file
- **THEN** the response is 201 with the full board, including its columns, cards and labels, and the board is in the user's board list

#### Scenario: Round trip
- **WHEN** user A exports a board, user B without boards or labels imports the file and exports the new board
- **THEN** both files are equal except for `exportedAt`, `createdAt` and `updatedAt`

#### Scenario: One time for everything
- **WHEN** a file with columns, cards and new labels is imported
- **THEN** `createdAt` and `updatedAt` of the board, every column, every card and every new label are the same instant, the time of the import

#### Scenario: Next card number
- **WHEN** a file with the cards 3, 7 and 109 is imported and a card is created in the new board
- **THEN** the new card has the number 110

#### Scenario: File without cards
- **WHEN** a file without cards is imported and a card is created in the new board
- **THEN** the new card has the number 1

#### Scenario: No token
- **WHEN** a client uploads a valid file without a token
- **THEN** the response is 401 `UNAUTHENTICATED`

### Requirement: Parts of an import request
The import SHALL use the first part named `file` and the first part named `key`, whatever file name or content type they carry, and also when they carry none. It SHALL NOT read `key` from the query string. The `key` part SHALL be read as UTF-8 text. Uploaded data SHALL NOT be written to disk.

#### Scenario: File part without a file name
- **WHEN** a valid file of 3 MB is sent as the part `file` without a file name
- **THEN** the response is 201

#### Scenario: Misleading content type
- **WHEN** a valid file is sent with the part content type `image/png` and the file name `photo.png`
- **THEN** the response is 201

#### Scenario: Long file name
- **WHEN** a valid file is sent with a file name of 255 characters that are four bytes long in UTF-8
- **THEN** the response is 201

#### Scenario: Two file parts
- **WHEN** a request has two parts named `file`, the first with the key `AAA` and the second with the key `BBB`
- **THEN** the created board has the key `AAA`

#### Scenario: Key in the query string
- **WHEN** a file with the key `CRD` is uploaded to `/api/v1/boards/import?key=ZZZ` without a `key` part
- **THEN** the created board has the key `CRD`

#### Scenario: Unknown part
- **WHEN** a request has a valid file and a part named `note` of 1 KB
- **THEN** the response is 201

### Requirement: Limits on extra parts
Parts other than `file` and `key` SHALL be ignored, with two exceptions: a request with any part over 5,242,880 bytes, or with more than 50 parts, SHALL be rejected with 413 `PAYLOAD_TOO_LARGE`. This is a known deviation from shared `board-export-format` ("Import upload").

#### Scenario: Oversized extra part
- **WHEN** a small valid file is sent with a part `note` of 5,242,881 bytes, and the whole request is smaller than 5,308,416 bytes
- **THEN** the response is 413 `PAYLOAD_TOO_LARGE` and nothing is stored

#### Scenario: Too many parts
- **WHEN** a valid file is sent together with 50 other small parts
- **THEN** the response is 413 `PAYLOAD_TOO_LARGE` and nothing is stored

### Requirement: Request parts are checked before the file content
A missing `file` part and an invalid `key` part SHALL be reported together as 400 `VALIDATION_FAILED`, before the content of the file is checked. This goes beyond shared `api-errors` ("Error precedence"), which puts 400 and 422 on one level. Pending for the shared spec.

#### Scenario: Invalid key and invalid file
- **WHEN** a PNG image is uploaded as `file` with the `key` part `C1`
- **THEN** the response is 400 `VALIDATION_FAILED` with exactly the field error `key` `INVALID_FORMAT`

#### Scenario: Missing file and invalid key
- **WHEN** a request has no `file` part and the `key` part `C`
- **THEN** the response is 400 `VALIDATION_FAILED` with exactly the field errors `file` `REQUIRED` and `key` `TOO_SHORT` with `min` 2

#### Scenario: Empty file part
- **WHEN** the `file` part is present and has no content
- **THEN** the response is 422 `INVALID_EXPORT_FILE`

#### Scenario: Invalid file and used key
- **WHEN** a file with an over-limit title is uploaded with a `key` part that one of the user's boards already has
- **THEN** the response is 422 `INVALID_EXPORT_FILE`

### Requirement: Key part rules
A present `key` part SHALL follow the rules of `boards` ("Key validation codes"). An empty or whitespace-only part SHALL be `REQUIRED` and SHALL NOT fall back to the file's key (pending for the shared spec). With a valid `key` part, `board.key` in the file SHALL NOT be checked at all, so it may be missing, invalid or of any type.

#### Scenario: Lowercase key part
- **WHEN** a valid file is uploaded with the `key` part `" crdb "`
- **THEN** the created board has the key `CRDB`

#### Scenario: Empty key part
- **WHEN** a valid file is uploaded with an empty `key` part, or with one that holds only spaces
- **THEN** the response is 400 `VALIDATION_FAILED` with exactly the field error `key` `REQUIRED`, and nothing is stored

#### Scenario: Broken key in the file
- **WHEN** a file whose `board.key` is missing, `"C1"` or `12` is uploaded with the `key` part `CRDB`
- **THEN** the response is 201 with the key `CRDB`

### Requirement: Strict reading of the file
The file SHALL contain exactly one JSON value. `null` SHALL NOT be accepted for any field the backend checks, also not for `description` and entries of arrays. A number with a fraction or exponent SHALL NOT count as an integer. Violations SHALL produce 422 `INVALID_EXPORT_FILE`.

#### Scenario: Null description
- **WHEN** a card in the file has `"description": null`
- **THEN** the response is 422 `INVALID_EXPORT_FILE`

#### Scenario: Null entry
- **WHEN** `columns`, `cards` or the `labels` of a card contain `null`
- **THEN** the response is 422 `INVALID_EXPORT_FILE`

#### Scenario: Fraction
- **WHEN** a file has `"formatVersion": 1.0` or a card with `"number": 7.0`
- **THEN** the response is 422 `INVALID_EXPORT_FILE`

#### Scenario: Number as text
- **WHEN** a card in the file has `"number": "7"`
- **THEN** the response is 422 `INVALID_EXPORT_FILE`

#### Scenario: Content after the JSON
- **WHEN** a valid export object is followed by another JSON value or by other text
- **THEN** the response is 422 `INVALID_EXPORT_FILE`

#### Scenario: JSON that is not an object
- **WHEN** the file contains `[]`, `null` or `"cardigan.board"`
- **THEN** the response is 422 `INVALID_EXPORT_FILE`

### Requirement: Unusual but readable files
When an object in the file has the same field twice, the last one SHALL count. A UTF-8 byte order mark at the start of the file SHALL be accepted. Content that the backend's JSON parser refuses for any reason, such as too deep nesting, SHALL produce 422 `INVALID_EXPORT_FILE`, also inside an unknown field, and SHALL NOT produce `INTERNAL_ERROR`.

#### Scenario: Field sent twice
- **WHEN** the first card of a valid file has `"title": "One"` and after it `"title": "Two"`
- **THEN** the response is 201 and the card has the title `Two`

#### Scenario: Byte order mark
- **WHEN** a valid file starts with the UTF-8 byte order mark
- **THEN** the response is 201

#### Scenario: Too deep nesting
- **WHEN** a valid file has an unknown field with arrays nested 100,000 levels deep
- **THEN** the response is 422 `INVALID_EXPORT_FILE`

### Requirement: Checking an upload takes time in proportion to its size
The time to read and check the `file` and `key` parts SHALL NOT grow quadratically with the length of a text, whatever characters it has.

#### Scenario: Combining marks in an unfavorable order
- **WHEN** a file of 5,242,880 bytes has one description that consists only of combining marks in descending order of their combining class
- **THEN** the response is 422 `INVALID_EXPORT_FILE` within 5 seconds

#### Scenario: Characters that decompose into several marks
- **WHEN** a file of 5,242,880 bytes has one description that consists only of the character U+0F73
- **THEN** the response is 422 `INVALID_EXPORT_FILE` within 5 seconds

#### Scenario: Combining marks in the key part
- **WHEN** a `key` part of 5,000,000 bytes consists only of combining marks in descending order of their combining class
- **THEN** the response is 400 `VALIDATION_FAILED` with `key` `TOO_LONG` within 5 seconds

### Requirement: Limit on card-label links
A file SHALL contain at most 10,000 links between cards and labels, counted over all cards. Names on one card that map to the same label SHALL count as one link. A file over the limit SHALL be rejected with 422 `INVALID_EXPORT_FILE`. Export SHALL NOT have this limit. This adds to shared `board-export-format` ("Import item limits"). Pending for the shared spec.

#### Scenario: At the limit
- **WHEN** a file has 2,000 cards with 5 different labels each
- **THEN** the response is 201

#### Scenario: One link over
- **WHEN** a file has 2,000 cards with 5 different labels each and one more card with one label
- **THEN** the response is 422 `INVALID_EXPORT_FILE`

#### Scenario: Repeated names count once
- **WHEN** a file has 2,000 cards with 5 different labels each, and one of these cards lists `bug` in addition to `Bug`
- **THEN** the response is 201

### Requirement: Import request size
The limits of shared `board-export-format` ("Import size limits") SHALL apply with and without a `Content-Length` header. Without one, the limit of the whole request SHALL apply up to the closing boundary of the multipart body, and bytes after it SHALL be ignored. This is a known deviation from shared `board-export-format`. The backend SHALL stop parsing once a limit is passed. A client that sends a rejected body of up to 10 MB SHALL receive the 413 response, not a closed connection.

#### Scenario: File at the limit
- **WHEN** a valid file padded to exactly 5,242,880 bytes is uploaded, once with `Content-Length` and once with chunked encoding
- **THEN** both responses are 201

#### Scenario: One byte over
- **WHEN** a file of 5,242,881 bytes is uploaded, once with `Content-Length` and once with chunked encoding
- **THEN** both responses are 413 `PAYLOAD_TOO_LARGE` and nothing is stored

#### Scenario: Whole request too large
- **WHEN** a small valid file is uploaded together with other parts, so that the request is larger than 5,308,416 bytes
- **THEN** the response is 413 `PAYLOAD_TOO_LARGE` and nothing is stored

#### Scenario: 6 MB file
- **WHEN** a client uploads a 6 MB file
- **THEN** the client receives the response 413 `PAYLOAD_TOO_LARGE` with a problem-details body

### Requirement: Multipart is parsed only for the import
Only `POST /api/v1/boards/import` SHALL accept a multipart body. Every other endpoint SHALL keep the limit of 262,144 bytes for every content type, with and without `Content-Length`, and SHALL NOT parse multipart or form-encoded bodies.

#### Scenario: Multipart to a JSON endpoint
- **WHEN** an authenticated client sends a small multipart body to `POST /api/v1/boards`
- **THEN** the response is 415 `UNSUPPORTED_MEDIA_TYPE`

#### Scenario: Large body to another endpoint
- **WHEN** an authenticated client sends 262,145 bytes of JSON to `POST /api/v1/boards`
- **THEN** the response is 413 `PAYLOAD_TOO_LARGE`

#### Scenario: Chunked form to a public endpoint
- **WHEN** a client without a token sends a chunked `application/x-www-form-urlencoded` body of 5,000,000 bytes to `POST /api/v1/auth/login`
- **THEN** the response is 415 `UNSUPPORTED_MEDIA_TYPE`, and the backend has not parsed the body as form parameters

#### Scenario: JSON to the import
- **WHEN** an authenticated client sends an export file as `application/json` to `POST /api/v1/boards/import`
- **THEN** the response is 415 `UNSUPPORTED_MEDIA_TYPE`

### Requirement: Broken multipart bodies
A multipart body that cannot be parsed SHALL produce 400 `MALFORMED_REQUEST` with an empty `fieldErrors`, and SHALL NOT be logged as an unexpected failure.

#### Scenario: No boundary
- **WHEN** an import request has the content type `multipart/form-data` without a boundary
- **THEN** the response is 400 `MALFORMED_REQUEST`

#### Scenario: Body ends early
- **WHEN** an import request's body ends in the middle of the `file` part, without the closing boundary
- **THEN** the response is 400 `MALFORMED_REQUEST` and nothing is stored

### Requirement: Rejected files are logged without their content
When a file is rejected with `INVALID_EXPORT_FILE`, the backend SHALL write one log entry at level INFO with the JSON path and the broken rule. The entry SHALL NOT contain any value from the file. The response SHALL NOT contain the path or the rule. A failed database write SHALL NOT log values of the written rows either. This covers every write in the app, because batching is turned on for all of them.

#### Scenario: Over-limit title
- **WHEN** the first card of the second column has a title of normalized length 201
- **THEN** one INFO entry contains `board.columns[1].cards[0].title` and `TOO_LONG` and no part of the title, and the response body contains neither

#### Scenario: Wrong type
- **WHEN** the third card of the first column has `"number": "zq9x"`
- **THEN** one INFO entry contains `board.columns[0].cards[2].number` and does not contain `zq9x`

#### Scenario: Failed write
- **WHEN** two register requests with the same email run at the same time and the database rejects the second
- **THEN** the log contains neither the email nor a password hash

### Requirement: Failed imports store nothing
When an import ends with any response other than 201, no board, column, card or label from it SHALL be stored, at whatever point it failed.

#### Scenario: Failure after part of the cards
- **WHEN** storing the cards of a valid file with new labels fails
- **THEN** the import fails, and the user's boards and labels are unchanged

#### Scenario: Used key with new labels
- **WHEN** a file with new labels is imported with a key that one of the user's boards already has
- **THEN** the response is 409 `CONFLICT` with the field error `key` `ALREADY_USED`, and no new label exists

#### Scenario: Two imports with the same key
- **WHEN** a user sends two imports of the same file at the same time
- **THEN** one response is 201, the other is 409 `CONFLICT` with `key` `ALREADY_USED`, and the user has exactly one new board

#### Scenario: Key taken while the import runs
- **WHEN** an open transaction has created a board with the key `CRD` for the user, an import of a file with the key `CRD` and new labels waits for it, and the transaction then commits
- **THEN** the response is 409 `CONFLICT` with the field error `key` `ALREADY_USED`, and nothing from the import is stored

### Requirement: Imports adapt to label changes
An import SHALL wait for an open transaction that is creating, renaming, recoloring or deleting a label with one of its names, and SHALL then use the result. A label that another request has created SHALL be reused. A label that is gone SHALL be created from the file. An import SHALL NOT fail because of such a change, unless the wait reaches the lock timeout or the other request waits for the import too.

#### Scenario: Label created meanwhile
- **WHEN** another request creates the label `docs` colored `BLUE` after the import found no such label, and the file has `Docs` colored `TEAL`
- **THEN** the import returns 201, its cards carry the label `docs` colored `BLUE`, and the user has one label with that name

#### Scenario: Label deleted meanwhile
- **WHEN** a transaction that deletes the user's label `Bug` is open while a file with `Bug` is imported, and then commits
- **THEN** the import returns 201 and its cards carry a new label `Bug` with the color from the file

#### Scenario: Two imports with the same new labels
- **WHEN** a user imports two files with different keys and the same new labels, listed in different orders, at the same time
- **THEN** both responses are 201 and each label exists once

#### Scenario: Overlapping new labels in opposite order
- **WHEN** an open transaction has created the label `m` for the user, two imports with different keys both wait, one file lists the new labels `a`, `m`, `z` and the other `z`, `m`, `a`, and the transaction then rolls back
- **THEN** both responses are 201 and the user has each of the three labels once

### Requirement: Label changes while an import runs
An import SHALL NOT lock the labels it reuses. A rename or recolor that commits after the import has matched the label SHALL count as made after the import. When a label the import uses is deleted, or a label is renamed to one of the file's new names, while the import runs, one of the two requests MAY fail with 500 `INTERNAL_ERROR` and SHALL then change nothing.

#### Scenario: Label deleted before the cards are stored
- **WHEN** a label is deleted after an import has matched it and before the import has stored its cards, which use the label
- **THEN** the delete succeeds without waiting, and the import fails with 500 `INTERNAL_ERROR` and nothing from it is stored

#### Scenario: Label changed before the cards are stored
- **WHEN** a label is renamed or recolored after an import has matched it and before the import has stored its cards, which use the label
- **THEN** both requests succeed, the change doesn't wait for the import, and afterwards the imported cards carry the changed label

### Requirement: Waits around an import are bounded
Waits of the import, and waits of label updates, label deletes and card updates for the import, SHALL be bounded by the configured lock timeout. A request that reaches it SHALL fail with 500 `INTERNAL_ERROR` and SHALL change nothing. Imports and card updates that use the same labels SHALL NOT wait for each other because of them.

#### Scenario: Locked label
- **WHEN** a transaction holds the row lock of a matched label that a card in the file carries longer than the configured lock timeout
- **THEN** the import fails with 500 `INTERNAL_ERROR` and nothing from it is stored

#### Scenario: Card update with the same label
- **WHEN** an import that uses the label `Bug` is running and another request attaches `Bug` to a card of another board
- **THEN** the card update completes without waiting for the import

### Requirement: Creating a label or board that a running import is storing
`POST /api/v1/labels` with a name, or `POST /api/v1/boards` with a key, that a running import is storing SHALL wait until the import ends, and SHALL then return 409 `CONFLICT` with `ALREADY_USED` if the import succeeded, or be handled as usual if it failed. This wait is bounded by the time limit of the import, not by the lock timeout.

#### Scenario: Label name taken by a running import
- **WHEN** a user creates the label `docs` while an import that has stored the new label `Docs` is still running, and the import then succeeds
- **THEN** the create returns 409 `CONFLICT` with `name` `ALREADY_USED`

#### Scenario: Board key used by an import that fails
- **WHEN** a user creates a board with the key `CRD` while an import that has stored a board with the key `CRD` is still running, and the import then fails
- **THEN** the create returns 201

### Requirement: Time limit for the database work
The database work of one import and of one export SHALL be cut off after a configured time, 30 seconds each by default. The request SHALL then fail with 500 `INTERNAL_ERROR`, and an import SHALL store nothing. The time to receive the request and to send the response SHALL NOT count. Pending for the shared spec.

#### Scenario: Import over the limit
- **WHEN** the limit is 1 second, the lock timeout is longer, and an import waits for a locked label for more than 1 second
- **THEN** the import fails, and nothing from it is stored

#### Scenario: Export over the limit
- **WHEN** the limit is 1 second and the reads of an export take longer
- **THEN** the export fails

### Requirement: Import and export operations in the API document
The OpenAPI document SHALL contain `exportBoard` (`GET /api/v1/boards/{boardId}/export`) and `importBoard` (`POST /api/v1/boards/import`) under the tag `Boards`. The 200 response of `exportBoard` SHALL be documented as `application/json` with a string of format `binary`. The request of `importBoard` SHALL be documented as `multipart/form-data` with the required binary property `file` and the optional string property `key`.

#### Scenario: Export operation
- **WHEN** the snapshot is inspected
- **THEN** `exportBoard` documents exactly the statuses 200, 401, 404 and 500, its 200 schema is `type: string` with `format: binary`, and no schema of the file's content is in the document

#### Scenario: Import operation
- **WHEN** the snapshot is inspected
- **THEN** `importBoard` documents exactly the statuses 201, 400, 401, 409, 413, 415, 422 and 500, 400 lists `VALIDATION_FAILED` and `MALFORMED_REQUEST`, 422 lists `INVALID_EXPORT_FILE`, and 201 has the full board schema

#### Scenario: Import request schema
- **WHEN** the snapshot is inspected
- **THEN** the only content type of the `importBoard` request is `multipart/form-data`, its schema has exactly the properties `file` (`type: string`, `format: binary`) and `key` (`type: string`), only `file` is required, and neither is nullable
