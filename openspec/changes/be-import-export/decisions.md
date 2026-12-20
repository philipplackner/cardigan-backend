# Decisions: be-import-export

Confirmed with Philipp Lackner on 2026-12-19.

**Workflow**: Test-first (careful-planning-tdd-stacked) — export format, round trip, size limits, invalid files, rollback and label matching are all observable over HTTP.

## Summary

This change adds two blocking endpoints to `:board` (breakdown chunk `be-import-export`, GitHub issue #3): a download of one complete board as a JSON file, and a multipart upload that recreates a board from such a file for the signed-in user, all or nothing. The behavior comes from the shared spec `board-export-format`. The decisions below settle the endpoint names, the open questions of the issue, two extra limits (card-label links and database time) and the technical approach.

## Decisions

### D1 — Paths and names
- **Question**: Which paths, operationIds and tag do the two endpoints get?
- **Decision**: `GET /api/v1/boards/{boardId}/export` (`exportBoard`) and `POST /api/v1/boards/import` (`importBoard`), both with the tag `Boards`.
- **Alternatives**: `POST /api/v1/board-imports`; an own tag `BoardTransfers`.
- **Why**: The fixed import path works with the existing exact-match size limit per path.
- **Depends on**: —

### D2 — Export response in the OpenAPI document
- **Question**: How does the 200 export response look in the document?
- **Decision**: A file download: `application/json` with `type: string`, `format: binary`. This is an exception to the `AGENTS.md` rule that every body is a named DTO, and that rule gets the exception written down.
- **Alternatives**: A typed `BoardExportDto` schema.
- **Why**: Clients only save the file. A typed schema would make them parse it and write it out again.
- **Depends on**: D1

### D3 — Key part before file content
- **Question**: Which error wins when both the `key` part and the file content are invalid?
- **Decision**: 400 `VALIDATION_FAILED`. The parts are checked before the file content is read. A missing `file` and an invalid `key` are reported together.
- **Alternatives**: 422 for the file first.
- **Why**: Cheap, and the user gets a field error they can fix.
- **Depends on**: —

### D4 — Empty key part
- **Question**: What does an empty or whitespace-only `key` part mean?
- **Decision**: An invalid key: 400 `VALIDATION_FAILED` with `key` `REQUIRED`. Clients leave the part out to use the file's key.
- **Alternatives**: Treat it as absent.
- **Why**: The part is present, so it is used and checked, as the shared spec says.
- **Depends on**: D3

### D5 — Label changes during an import
- **Question**: What happens when another request creates, renames or deletes a label the import needs?
- **Decision**: The import reuses a label that another request has created, and creates one that was deleted before the import looked for it. It takes no lock on the labels it reuses. If such a label is deleted, or renamed to one of the file's new names, while the import runs, one of the two requests may fail with 500 and changes nothing.
- **Alternatives**: Lock matched labels until the import ends, and take the import's own label inserts back before it waits for another request. This was the first decision and was implemented.
- **Why**: Changed on 2026-12-20 after the code review of pull request #6. The locks needed a savepoint, an undo and a retry loop, only for a user who changes a label during their own import. The import can be repeated, because a failed one stores nothing.
- **Depends on**: —

### D6 — Limit on card-label links
- **Question**: Should there be an extra limit on card-label links, since a 5 MB file can hold about 1,000,000 of them?
- **Decision**: At most 10,000 card-label links per file. A file over it is invalid (422 `INVALID_EXPORT_FILE`).
- **Alternatives**: 100,000 links; no limit; 50 labels per card.
- **Why**: With about 3 labels per card, 100,000 would mean 33,000 cards, which no real user has. Accepted side effect: export has no such limit, so a board with more links can't be imported again.
- **Depends on**: —

### D7 — Maximum time
- **Question**: Is there a maximum time for an import or export, and what does it cover?
- **Decision**: 30 seconds for each, as config values under `cardigan.board`. It covers only the database work, not upload or download. Over the limit the response is 500 `INTERNAL_ERROR`, and an import stores nothing.
- **Alternatives**: No limit; import only; 60 or 120 seconds; the whole request.
- **Why**: A stuck request shouldn't hold label locks and a database connection for long, and a slow phone connection should never cause a 500.
- **Depends on**: —

### D8 — Shared specs
- **Question**: Where are decisions recorded that go beyond the shared specs (D3, D4, D6, D7)?
- **Decision**: In this change's specs, marked as pending for `cardigan-specs`. The user changes the shared specs separately, and nothing here waits for it.
- **Alternatives**: Change the shared specs first; keep them as backend details only.
- **Why**: Same approach as the email storage deviation.
- **Depends on**: D3, D4, D6, D7

### D9 — Delivery of the 413
- **Question**: How do clients reliably see the 413 when the server rejects an upload before reading all of it?
- **Decision**: Tomcat reads up to 10 MB of a rejected body (`server.tomcat.max-swallow-size`), on every path.
- **Alternatives**: No upper bound; keep the 2 MB default.
- **Why**: Covers realistic oversized files. Beyond about 10 MB a client may see a connection error instead.
- **Depends on**: —

### D10 — Writing the rows
- **Question**: How does an import write up to 20,000 cards?
- **Decision**: Hibernate batching: new `insertAll` methods on the repositories that persist the existing entities, with `hibernate.jdbc.batch_size` set for the app.
- **Alternatives**: Plain JDBC batches.
- **Why**: One mapping per table.
- **Depends on**: —

### D11 — Adversarial pass
- **Question**: Does the implementation include the optional adversarial test pass with mutation testing?
- **Decision**: Yes.
- **Alternatives**: No.
- **Why**: Import parses untrusted files and has many validation rules.
- **Depends on**: —

### D12 — Proposals accepted with the final confirmation
These were not asked one by one. They were shown as proposals in the final summary, and the user accepted them.
- Multipart is parsed only on the import path. Every other endpoint keeps the 256 KB limit.
- The uploaded file is held in memory and never written to disk. There is no limit on simultaneous imports, so many at once use more memory.
- A broken multipart body is 400 `MALFORMED_REQUEST`.
- If a part is sent twice, the first one counts.
- `null` makes the file invalid, also for `description` (logged as `REQUIRED`, see D13). `1.0` is not an integer. Extra content after the JSON value makes the file invalid.
- A label listed twice on one card counts as one link for D6.
- A rejected file is logged at INFO with the JSON path and the rule, never with values from the file.
- The import returns the same full board as `getBoard`.
- Nothing breaking, no new tables or columns, no new dependencies.

### D13 — Rule logged for null
- **Question**: Which rule does the log entry name for a `null` value?
- **Decision**: `REQUIRED`, the same as for a missing value. The response is 422 either way.
- **Alternatives**: `WRONG_TYPE`.
- **Why**: Same rule as everywhere else in the API. Raised by the test plan and answered after the final confirmation.
- **Depends on**: D12

### D14 — Unusual JSON
- **Question**: What happens with a field sent twice, a byte order mark, or nesting deeper than the parser allows?
- **Decision**: The last duplicate wins and a UTF-8 byte order mark is accepted. Anything the parser refuses is 422 `INVALID_EXPORT_FILE`, never a 500.
- **Alternatives**: Reject duplicates and byte order marks too.
- **Why**: Some editors add a byte order mark. Raised by the test plan and answered after the final confirmation.
- **Depends on**: —

### D15 — Oversized extra part
- **Question**: Is a 413 acceptable for a part other than `file` that is over 5,242,880 bytes, although the shared spec says other parts are ignored?
- **Decision**: Yes, as a known deviation.
- **Alternatives**: Check the size of `file` in our own code.
- **Why**: Only a client that sends a useless part of about 5 MB is affected. Raised by the test plan and answered after the final confirmation.
- **Depends on**: —

### D16 — Bytes after the multipart body
- **Question**: Does the limit of the whole request also cover bytes after the closing boundary when a request has no `Content-Length`?
- **Decision**: No, as a known deviation from shared `board-export-format`. The limit applies up to the closing boundary, and Tomcat discards the bytes after it.
- **Alternatives**: Count them with a Tomcat valve that runs on every request of the app. This was implemented first.
- **Why**: Such bytes are never parsed or stored, and real clients send nothing there except a line break. Changed on 2026-12-20 after the code review of pull request #6.
- **Depends on**: —

## Settled by existing rules

Recorded here, not asked again.

- File format, label matching, item limits, size limits, key handling, card numbers and times — source: shared `board-export-format`.
- 401, 413, 415, 400 malformed, 404, 400/422, 409 in this order — source: shared `api-errors` "Error precedence".
- A missing `file` and an invalid `key` are both listed — source: shared `api-errors` "Validation errors report all broken fields".
- 201 with the full created resource — source: shared `api-conventions` "Success status codes and bodies".
- Pull requests target `dev` — source: `AGENTS.md` "Branches".

## Facts

- Multipart is turned off because Tomcat parses parts from its own buffer, past `RequestSizeLimitFilter` — source: `app/src/main/resources/application.yaml`, `RequestSizeLimitE2eTest`.
- `cardigan.web.max-request-body-size-per-path` matches exact request paths — source: `RequestSizeLimitFilter.kt`.
- `ErrorCode.INVALID_EXPORT_FILE` exists, but no exception maps to it — source: `ErrorCode.kt`, `CommonExceptionHandler.kt`.
- `JpaCardRepository.save` runs one query for the stored label IDs per card — source: `JpaCardRepository.kt`.
- No JDBC batch size and no transaction or request timeout are configured — source: `application.yaml`.
- Labels are locked before boards everywhere — source: `CardService.kt`, `LabelService.kt`.
- The local `cardigan-shared-specs` checkout is at `b53f0e1`, the commit the issue links to — source: `git log`.

## Out of scope

- Async import or export jobs.
- Importing other tools' formats.
- Exporting several boards at once.
- Mobile and web UI.
- Changes to the shared specs repo.

## Deferred

None.
