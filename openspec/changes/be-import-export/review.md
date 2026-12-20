# Artifact review: be-import-export

**Verdict:** Ready
**Reviewed:** 2026-12-19, schema `careful-planning-tdd-stacked`, repo kind `code`

| Reviewer | Blocker | Major | Minor |
|---|---|---|---|
| Testability | 0 | 3 | 4 |
| Security | 1 | 3 | 4 |
| Hidden assumptions | 0 | 2 | 1 |
| Design contract | 0 | 3 | 3 |

The table counts findings as reported (24). After merging A1 with D2 and A2 with S7, 22 remain: 1 blocker, 10 major, 11 minor.

IDs like D1 to D6 in finding headings are findings of the design contract reviewer. Inside finding texts, D5, D7, D9, D10, D12, D13, D14 and D15 usually mean entries of `decisions.md`.

## Conflicts between reviewers

### A3 and D4: batch size in the test configuration
Both found the same defect: design.md says the existing persistence tests cover JDBC batching "once the setting is in the test context", but no task puts it there.

- **A3 proposes** setting `hibernate.jdbc.batch_size: 100` in `application-test.yaml` of the `:common` test fixtures, so all persistence and module tests of `:board` and `:user` write like production.
- **D4 proposes** not doing that, because the `test` profile file overrides `application.yaml` in `:app`, and C05 could then pass with the real setting missing. Instead, C34 sets the batch size itself, as C46 already does.

They can't both apply, because A3 adds the setting to the file that D4 wants to keep it out of.

**User's decision:** D4's fix. The batch size stays out of `application-test.yaml`.

## Findings

### S1: A 5 MB file of combining marks can block a CPU core for a very long time
**Status:** applied with edits. A test run confirmed the quadratic time (80,000 marks take 3.4 s, and doubling the count roughly quadruples the time). It also showed that U+0F73, U+0F75 and U+0F81 get past the proposed sort, because their combining class is 0 although they decompose into marks. The design now decomposes them first, and the spec has a scenario for it. With that, 2.6 million marks take about 0.2 s, and 300,000 random strings gave the same result as plain NFC
- Severity: blocker - any registered user can stop the whole server with a few valid-sized uploads, and no limit in the change applies
- Location: design.md > Reading the file, step 2; specs/board-import-export/spec.md (no requirement)
- Current text: "A walk in document order normalizes and checks every value with `normalizeText`, `checkText`, `normalizeBoardKey`, `checkBoardKey` and `foldCase`"
- Problem: `normalizeText` runs on the raw text before any length check. The JDK's NFC code puts combining marks into canonical order by insertion: for every out-of-order mark it walks back over all marks with a higher class (`ReorderingBuffer.insert`). One long run in an unfavorable order takes quadratic time. The `key` part has the same problem, because it may be almost 5 MB and is normalized before the file is read.
- Failure scenario: one description fills the 5 MB with about 2.6 million two-byte marks, the first half with a higher combining class than the second. That is over 10^12 steps, so many minutes to hours. The 30-second limit covers only database work. Virtual threads don't help with CPU work, so one such request per core stops all requests. Existing endpoints have the same weakness, but a 256 KB body makes it about 400 times smaller.
- Proposed fix:
  - In design.md, "Reading the file", after step 2, add: "Before a text from the file or the `key` part reaches `normalizeText`, every run of code points with a non-zero canonical combining class is sorted by that class with a stable sort (`UCharacter.getCombiningClass` from ICU4J). The result is canonically equivalent, so the normalized text is the same, but the JDK's normalizer no longer needs its quadratic reordering. The sort lives in `:board` `domain/text` and is also used by `normalizeBoardKey`."
  - In spec.md, add:
    ```
    ### Requirement: Checking an upload takes time in proportion to its size
    The time to read and check the `file` and `key` parts SHALL NOT grow quadratically with the length of a text, whatever characters it has.

    #### Scenario: Combining marks in an unfavorable order
    - **WHEN** a file of 5,242,880 bytes has one description that consists only of combining marks in descending order of their combining class
    - **THEN** the response is 422 `INVALID_EXPORT_FILE` within 5 seconds

    #### Scenario: Combining marks in the key part
    - **WHEN** a `key` part of 5,000,000 bytes consists only of such marks
    - **THEN** the response is 400 `VALIDATION_FAILED` with `key` `TOO_LONG` within 5 seconds
    ```
  - In tests.md, add a unit test for each scenario, plus one that compares the result with plain `normalizeText` for short mixed runs.
  - Alternative: reject a trimmed text with more than four times its limit in code points before normalizing. That needs no sorting, but a file with hundreds of descriptions just under the limit still costs billions of steps. Fixing `normalizeText` in `:common` would also protect existing endpoints, but needs ICU4J there, which is the user's decision.
- Upstream: no

### S2: The higher Tomcat form limit applies to public endpoints and bypasses the 256 KB limit
**Status:** applied
- Severity: major - it breaks a stated requirement and raises an unauthenticated memory cost for the whole app
- Location: design.md > Configuration (`server.tomcat.max-http-form-post-size`); spec.md > Multipart is parsed only for the import
- Current text: "Every other endpoint SHALL keep the limit of 262,144 bytes and SHALL NOT parse multipart bodies."
- Problem: for a form-encoded POST to a `@RequestBody` endpoint, Spring rebuilds the body from `getParameterMap()` before it decides on 415. `LimitedRequest` only wraps `getInputStream` and `getReader`, so Tomcat reads the form itself, up to `max-http-form-post-size`. The change raises that from 2 MB to 5,308,416 bytes on every path. The same call would also make Tomcat parse a multipart body, because the multipart config applies to the whole `DispatcherServlet`.
- Failure scenario: an anonymous client sends many chunked 5 MB form bodies to `/api/v1/auth/login`. There is no `Content-Length` for the filter to reject, and the rate limit isn't reached. Each request buffers 5 MB, decodes it and URL-encodes it again, then gets 415. `RequestSizeLimitE2eTest` tests a chunked form only with `PUT`, so it stays green.
- Proposed fix:
  - In design.md, "Public surface" > `:common`, add: "`RequestSizeLimitFilter` calls `getInputStream()` on the container's request before it passes it on, for every path that isn't in `cardigan.web.multipart-paths`. Tomcat then never parses a form or multipart body through `getParameter...`, so every read goes through the counted stream."
  - In spec.md, replace the quoted sentence with: "Every other endpoint SHALL keep the limit of 262,144 bytes for every content type, with and without `Content-Length`, and SHALL NOT parse multipart or form-encoded bodies."
  - Add:
    ```
    #### Scenario: Chunked form to a public endpoint
    - **WHEN** a client without a token sends a chunked `application/x-www-form-urlencoded` body of 5,000,000 bytes to `POST /api/v1/auth/login`
    - **THEN** the response is 415 `UNSUPPORTED_MEDIA_TYPE`, and the backend has not parsed the body as form parameters
    ```
  - In tests.md, add a `RequestSizeLimitFilter` unit test that the container's input stream is claimed on other paths and not on the import path.
- Upstream: no

### S3: JDBC batching writes user data and password hashes into the log when a write fails
**Status:** applied
- Severity: major - a race that anyone can cause puts an email and its bcrypt hash into the log, and the change introduces it for every table
- Location: design.md > Configuration (`hibernate.jdbc.batch_size`) and Risks, "The batch size changes how every write in the app is sent"
- Current text: "The order of statements within a flush stays the same."
- Problem: with a batch size above 1, Hibernate sends even single-row inserts with `executeBatch`. When a batch fails, pgjdbc builds the message "Batch entry ... was aborted" with the full SQL including all bound values, because `logServerErrorDetail` is on by default. Hibernate logs that message at WARN. Unhandled failures are logged again with a stack trace by `CommonExceptionHandler`. Hibernate also takes the constraint name from the first match in this message, so user text in it can hide the real name.
- Failure scenario: two register requests with the same email arrive together. The second insert fails on the unique constraint, and the log has the email and password hash in clear text. Likewise, an import cut off at 30 seconds logs a card's title and description. If a board name contains the driver's wording for a constraint, a key race gives 500 instead of 409.
- Proposed fix:
  - In design.md, "Configuration", add the row: "| `spring.datasource.hikari.data-source-properties.logServerErrorDetail` | `false` | With batching, the driver otherwise puts all bound values of a failed row into the exception message, which Hibernate logs |". The constraint name stays in the message, so the existing unique-violation mapping keeps working.
  - In spec.md, add to "Rejected files are logged without their content": "A failed database write SHALL NOT log values of the written rows either. This covers every write in the app, because batching is turned on for all of them."
  - Add:
    ```
    #### Scenario: Failed write
    - **WHEN** two register requests with the same email run at the same time and the database rejects the second
    - **THEN** the log contains neither the email nor a password hash
    ```
  - In tests.md, add an E2E test for this scenario with captured output, and a variant of A44 whose board name contains the text `constraint "x"` and still gives 409.
- Upstream: no

### S4: Item limits are applied only after the whole file was turned into objects
**Status:** applied with edits. Entries of a field that is sent twice count only for the last one (D14)
*Orchestrator note on the fix:* D14 says the last duplicate field wins (test C47). The entry counters must therefore start again when `columns`, `cards` or `labels` appears a second time in the same object, or a valid file could be rejected.
- Severity: major - a few crafted uploads can exhaust the heap, and the design states a bound that doesn't hold
- Location: design.md > Reading the file ("Order of the checks"), and Risks, first entry
- Current text: "Size and item limits bound one import, not all of them together."
- Problem: the order is "JSON and types" first, then the item limits. A 5 MB file can hold about 1.7 million empty objects in `cards`, `labels` or `columns`, and each becomes an object before anything is counted. `board.key` is untyped, so a huge nested value there is built too, even when a `key` part makes it irrelevant. The design rejects the `JsonNode` tree for this same reason.
- Failure scenario: each crafted file takes roughly 60 to 100 MB of live heap plus garbage. The Docker image sets no heap size, so a 1 GB container gets about 256 MB by default. A handful of parallel uploads from one account causes an `OutOfMemoryError` for everyone. D12 accepts many imports at once, but not this factor per import.
- Proposed fix:
  - In design.md, step 1 of "Reading the file", add: "The reader keeps at most 201 columns, 20,001 cards over all columns and 501 labels. Further entries are skipped without building objects, which is enough for the item limit check to fail. `board.key` is kept only when it is a string; for any other value only its JSON type is remembered." The order of the checks and the logged rules stay as they are, except that the types of skipped entries aren't checked.
  - In tests.md, add a unit test with 1,500,000 empty objects in `cards`, and the same for `labels` and `columns`, that expects `TOO_MANY_...` and checks that the parsed model holds no more entries than the limit plus one.
- Upstream: no

### T1: "As if those requests had finished before it" contradicts the label-lock requirement
**Status:** applied with edits. Same meaning, shortened for the validator
- Severity: major - two correct tests written from neighbouring requirements would expect opposite results.
- Location: specs/board-import-export/spec.md > Imports adapt to label changes (requirement text), against "An import holds its labels until it ends" > Label delete during an import
- Current text: "When other requests create, rename or delete labels while an import runs, the import SHALL end as if those requests had finished before it, and SHALL NOT fail because of them, unless a wait reaches the lock timeout."
- Problem: The sentence covers every label change during the import. The next requirement makes a change wait once the import has matched the label, so that change takes effect *after* the import. The two orders give different end states. "Recolor" is also missing here, although C39 tests it.
- Failure scenario: A label `Bug` is deleted while an import that has already matched it is running. By the first requirement, the delete came first, so the cards carry a newly created `Bug`. By the scenario "Label delete during an import" (A48), no card carries the label afterwards. C41 conflicts in the same way: its import returns the old name and color.
- Proposed fix: In specs/board-import-export/spec.md, replace the quoted sentence with: "A label create, rename, recolor or delete that commits before the import has matched or created that label SHALL be treated as finished before the import. A later change of that label waits, as "An import holds its labels until it ends" defines, and SHALL be treated as made after the import. An import SHALL NOT fail because of such changes, unless a wait reaches the lock timeout."
- Upstream: no
- Test sketch:
  - Level: integration
  - Arrange and act: Start a rename of `Bug` once before the import's label lookup (open transaction, then commit) and once while the import is paused after its lookup.
  - Passes when: In the first case the cards carry a new `Bug` next to `Defect`. In the second, the import returns `Bug`, and the stored cards carry the same label ID, now named `Defect`.
  - Fails when: Labels are resolved in a transaction of their own. The second rename then finishes before the import ends.

### T2: The two race scenarios can pass with the bug they are meant to catch
**Status:** applied
- Severity: major - they are the only tests of the concurrent key clash and of the label insert order, and both depend on timing.
- Location: specs/board-import-export/spec.md > Failed imports store nothing > Two imports with the same key; Imports adapt to label changes > Two imports with the same new labels; tests.md > A44, A47
- Current text: "**WHEN** a user sends two imports of the same file at the same time" and "**WHEN** a user imports two files with different keys and the same new labels, listed in different orders, at the same time"
- Problem: "At the same time" isn't a state a test can set up. A44 and A47 start two requests behind a barrier and repeat 10 or 20 times. If one import is past the critical point before the other reaches it, the round proves nothing. The plan already has the tool for a fixed order: the open transaction of A45 and A48.
- Failure scenario: `insertAllUnlessNameUsed` inserts in file order. The insert is a single short statement, so all 20 rounds of A47 may miss the overlap. The test is green, and production deadlocks with a 500. A44 has the same weakness: if the first import commits early, the second is stopped by the pre-check, and the database clash is never exercised.
- Proposed fix: In specs/board-import-export/spec.md, keep both scenarios and add one to each requirement.

  Under "Failed imports store nothing":
  ```
  #### Scenario: Key taken while the import runs
  - **WHEN** an open transaction has created a board with the key `CRD` for the user, an import of a file with the key `CRD` and new labels waits for it, and the transaction then commits
  - **THEN** the response is 409 `CONFLICT` with the field error `key` `ALREADY_USED`, and nothing from the import is stored
  ```
  Under "Imports adapt to label changes":
  ```
  #### Scenario: Overlapping new labels in opposite order
  - **WHEN** an open transaction has created the label `m` for the user, two imports with different keys both wait, one file lists the new labels `a`, `m`, `z` and the other `z`, `m`, `a`, and the transaction then rolls back
  - **THEN** both responses are 201 and the user has each of the three labels once
  ```
  In tests.md, add one E2E test for each with the open-transaction helper ("wait until n sessions wait", n = 1 and n = 2), and add both scenarios to the coverage table. Task 1.1 and slices.md must name the new IDs. A44 and A47 can stay as extra stress tests.
- Upstream: no
- Test sketch:
  - Level: integration (E2E)
  - Arrange and act: Insert the label `m` in an open transaction, start both imports, wait until two sessions wait for a lock, roll back.
  - Passes when: Both imports are 201 and each label exists once. With sorted inserts, one import waits on `m` and the other on `a`, so there is no cycle.
  - Fails when: Labels are inserted in file order. One import holds `a`, the other holds `z`, and both wait for `m`. After the rollback they wait for each other, Postgres aborts one, and that import answers 500. For the key scenario: the unique violation isn't mapped, and the test sees 500 instead of 409.

### T3: The spec says nothing about the accepted 413 for extra parts
**Status:** applied with edits. The exceptions are a requirement of their own, "Limits on extra parts"
*Orchestrator note:* the size exception is settled by D15. The exception for more than 50 parts is only in design.md and needs your confirmation.
- Severity: major - the shared spec says other parts are ignored, D15 accepts a 413, and this spec records neither exception. Valid tests can disagree.
- Location: specs/board-import-export/spec.md > Parts of an import request > Unknown part
- Current text: "**WHEN** a request has a valid file and a part named `note`" / "**THEN** the response is 201"
- Problem: The result depends on the size of `note`, and the WHEN doesn't set it. Over 5,242,880 bytes the answer is 413 (D15). More than 50 parts also give 413. That second case is only in design.md > Risks, and decisions.md doesn't contain it. tests.md covers neither case.
- Failure scenario: The adversarial pass (8.1) takes its expected results from the artifacts. It sends a tiny file and a `note` of 5,242,881 bytes, which is under the request limit of 5,308,416. The spec says 201 and the server answers 413, so this is reported as a bug. Someone then "fixes" it against D15.
- Proposed fix: In specs/board-import-export/spec.md, replace the WHEN of "Unknown part" with "**WHEN** a request has a valid file and a part named `note` of 1 KB". Add to the requirement text: "Other parts SHALL be ignored, with two exceptions: a request with any part over 5,242,880 bytes, or with more than 50 parts, SHALL be rejected with 413 `PAYLOAD_TOO_LARGE`. This is a known deviation from shared `board-export-format` ("Import upload")." Add:
  ```
  #### Scenario: Oversized extra part
  - **WHEN** a small valid file is sent with a part `note` of 5,242,881 bytes, and the whole request is smaller than 5,308,416 bytes
  - **THEN** the response is 413 `PAYLOAD_TOO_LARGE` and nothing is stored

  #### Scenario: Too many parts
  - **WHEN** a valid file is sent together with 50 other small parts
  - **THEN** the response is 413 `PAYLOAD_TOO_LARGE` and nothing is stored
  ```
  Add both to tests.md as a parameterized E2E test. The user needs to confirm the 50-part limit, because only the size exception was decided. I recommend documenting it. The alternative is to raise Tomcat's part limit.
- Upstream: no
- Test sketch:
  - Level: integration (E2E)
  - Arrange and act: Import F with a `note` part of 5,242,881 bytes, and F with 50 small extra parts.
  - Passes when: Both are 413 with a problem body, and the row counts are unchanged.
  - Fails when: The limit error is mapped as a generic multipart error, and the test sees 400 `MALFORMED_REQUEST`.

### A1 / D2: Creating a label or board with a name or key the import is storing waits without the lock timeout
**Status:** applied with edits. The wait of label and board creates is a requirement of its own, with two scenarios · merged duplicate. Both recommend the same fix. The wording in A1 is more complete, because it also covers card updates and the 409 after the wait.

**As reported in A1:**

- Severity: major - the spec promises a bound that the design doesn't deliver for two existing endpoints. The waits are limited in practice by the import's 30-second limit.
- Location: `specs/board-import-export/spec.md` > An import holds its labels until it ends. Also `design.md` > Public surface (`limitLockWaits`).
- Current text: "Waits of the import and waits for the import SHALL be bounded by the configured lock timeout. A request that reaches it SHALL fail with 500 `INTERNAL_ERROR` and SHALL change nothing."
- Assumption: every request that can wait for an import sets a lock timeout itself.
- Problem: this is true for a label update, a label delete and a card update. It is false for two others:
  - `LabelService.create` runs `existsByOwnerAndNameKey` and then `saveAndFlush`, with no `limitLockWait`.
  - `BoardService.create` also sets no timeout. The design even says "`BoardService.create` keeps its behavior".
  - Both block on the unique index while an import holds an uncommitted row with the same name or key.
  - The main spec `labels` > "Waits for a label are bounded" doesn't promise a bound for label creation either.
- Failure scenario: a large import has inserted the new label `Docs` and is writing cards. The user sends `POST /api/v1/labels` with `docs`. By this spec, the request ends with 500 after 5 seconds. In the planned code it waits until the import ends, up to about 30 seconds, and then returns 409. One implementer adds a timeout to both create services, another leaves them. C40 only tests the import's own waits and C41 only tests label updates, so no test notices.
- Proposed fix: in `spec.md`, replace the two quoted sentences with:

  > Waits of the import, and waits of label updates, label deletes and card updates for the import, SHALL be bounded by the configured lock timeout. A request that reaches it SHALL fail with 500 `INTERNAL_ERROR` and SHALL change nothing. `POST /api/v1/labels` with a name, or `POST /api/v1/boards` with a key, that a running import is storing SHALL wait until the import ends, and SHALL then return 409 `CONFLICT` with `ALREADY_USED` if the import succeeded, or be handled as usual if it failed.

  In `design.md`, after "`BoardService.create` keeps its behavior.", add:

  > The same goes for `LabelService.create`. Both can wait for an import that is storing the same key or name, at most until the import's own time limit ends it.

  Alternative (the user's choice): call `limitLockWaits()` in both create services, so they also fail with 500 after 5 seconds. That changes shipped endpoints and needs tests for them.
- Upstream: no

**As reported in D2:**

- Severity: major - the requirement is false for two existing endpoints, the design knowingly leaves one of them unchanged, and no test covers it
- Location: specs/board-import-export/spec.md > "An import holds its labels until it ends"; design.md > Public surface > `limitLockWaits()`
- Current text: spec: "Waits of the import and waits for the import SHALL be bounded by the configured lock timeout." design: "`BoardService.create` keeps its behavior."
- Problem: `SET LOCAL lock_timeout` is only issued in `JpaBoardRepository.lockByIdAndOwner`, `JpaLabelRepository.findByIdAndOwnerIdForUpdate` and `lockAllByIdsAndOwnerId`. `BoardService.create` and `LabelService.create` call none of these. A create that hits a key or label name the import has inserted but not committed waits on the unique index with no lock timeout. The design mentions this gap for the import's own waits, but not for waits in the other direction.
- Failure scenario: An import runs for 20 seconds and has inserted the new label `Docs`. `POST /api/v1/labels` with `Docs`, or `POST /api/v1/boards` with the import's key, waits up to 20 seconds. The spec says it must fail after 5. A verifier reports a violation, or an implementer changes two other services that aren't in the tasks.
- Proposed fix (recommended, it matches the design and D5, which only covers matched labels): in spec.md, replace the quoted sentence and the one after it with:
  "Waits of the import, and waits of a label rename, recolor or delete for the import, SHALL be bounded by the configured lock timeout. A request that reaches it SHALL fail with 500 `INTERNAL_ERROR` and SHALL change nothing. A board create with the import's key and a label create with the name of a label the import is creating SHALL wait until the import ends, which the time limit for the database work bounds."
  In design.md, extend "`BoardService.create` keeps its behavior." with: "So does `LabelService.create`. Both can wait for a running import that uses the same key or creates the same label name, at most until the import's time limit ends it."
  Alternative: call `limitLockWaits()` in `BoardService.create` and add the same for `LabelService.create`, with a task and a test for each. This changes existing behavior and is for the user to decide.
- Upstream: no

### A2 / S7: The 30-second limit relies on a cancel request getting through the Supabase pooler
**Status:** applied · merged duplicate. Severity is the higher one (A2: major, S7: minor).

**As reported in A2:**

- Severity: major - if it doesn't hold, the limit of D7 silently has no effect on a blocked or slow statement, and the planned tests can't show it.
- Location: `design.md` > Time limits. Also `tasks.md` > 9.2.
- Current text: "Hibernate passes the remaining time to every statement, and Postgres cancels a statement that exceeds it."
- Assumption: a running statement is really cancelled on the hosted database, as it is on a direct Postgres connection.
- Problem: Postgres doesn't know this timeout.
  - Hibernate calls `PreparedStatement.setQueryTimeout`. The driver (pgjdbc 42.7.13) then starts a client-side timer.
  - When the timer fires, the driver opens a second connection and sends a cancel request. In `QueryExecutorBase.sendQueryCancel`, that request goes out without TLS negotiation, and an `IOException` is only logged at FINEST ("Safe to ignore").
  - Dev connects through the Supabase session pooler with `sslmode=require`. The pooler has to accept this cancel request and forward it to the right server connection. No artifact says so.
  - C43 and C44 run against a direct Testcontainers Postgres. Task 9.2 only checks that a successful import finishes in time.
- Failure scenario: an export or import statement hangs on the hosted database. The driver's cancel request is dropped and nothing is logged. The statement keeps running past 30 seconds, and an import keeps its label locks and its database connection. This is exactly what D7 is meant to prevent.
- Proposed fix: in `design.md`, replace the quoted sentence with:

  > Hibernate passes the remaining time to every statement as the JDBC query timeout. The Postgres driver enforces it on the client: it sends a cancel request over a second connection and ignores a failure to do so. The limit therefore depends on the Supabase pooler forwarding cancel requests, which the tests against Testcontainers don't cover. Task 9.2 checks it on dev. If the cancel doesn't arrive, both transactions also set `SET LOCAL statement_timeout`, which the server enforces itself.

  In `tasks.md`, add to 9.2:

  > Also start the app with `cardigan.board.export-timeout-seconds=1`, hold `LOCK TABLE board_service.cards IN ACCESS EXCLUSIVE MODE` in another session on dev for 10 seconds, and export a board. Verify that the export fails with 500 while the lock is still held.

  Alternative: set `SET LOCAL statement_timeout` from the start and skip the dev check.
- Upstream: no

**As reported in S7:**

- Severity: minor - lock waits are bounded by the server itself, so only long-running statements are affected, and I couldn't confirm the pooler's behaviour
- Location: design.md > Time limits; tasks.md > 9.2
- Current text: "Hibernate passes the remaining time to every statement, and Postgres cancels a statement that exceeds it."
- Problem: Postgres doesn't know the limit. pgjdbc runs a timer in the app and sends a cancel request over a second connection, and it ignores errors while doing so. C43 and C44 connect directly to Testcontainers, while dev uses the Supabase session pooler.
- Failure scenario: the pooler drops the cancel request. A slow import keeps its connection and label locks past 30 seconds, which is what D7 wants to prevent, while all tests are green.
- Proposed fix:
  - In design.md, replace the quoted sentence with: "Hibernate passes the remaining time to every statement. The JDBC driver sends a cancel request over a second connection when it is reached, so the pooler has to pass cancel requests on."
  - In tasks.md, add to 9.2: "Also start the app with `cardigan.board.export-timeout-seconds=1` against the dev database, export a board whose reads take longer than that, and verify in `pg_stat_activity` that the statement was cancelled and the connection is free."
  - Alternative: also set `statement_timeout` with `SET LOCAL` at the start of both transactions, so that Postgres enforces it itself.
- Upstream: no

### D1: The import limit contradicts a scenario in the main spec `error-responses`
**Status:** applied
- Severity: major - after archiving, two main specs would demand different responses for the same request, and the proposal says no existing capability changes
- Location: proposal.md > Capabilities > Modified Capabilities; missing delta for `openspec/specs/error-responses/spec.md` > "Errors raised outside controllers use the same body" > "Oversized body with Content-Length"
- Current text: proposal.md: "### Modified Capabilities\n\nNone." Main spec: "**WHEN** an authenticated client sends a body with `Content-Length` 307200 to any `/api/v1` path - **THEN** the response is 413 `PAYLOAD_TOO_LARGE`"
- Problem: This change raises the limit for `/api/v1/boards/import` to 5,308,416 bytes. A 307,200-byte body to that path is then no longer 413. The main spec says it is, for any `/api/v1` path.
- Failure scenario: A user uploads a 300 KB export file. `board-import-export` requires 201 and `error-responses` requires 413. Someone who later writes or repairs a test from `error-responses` pins the wrong behavior, or "fixes" the import limit.
- Proposed fix:
  1. In proposal.md, replace the "None." under "Modified Capabilities" with:
     ```
     - `error-responses`: the 413 for a body with `Content-Length` 307200 no longer applies to the import path, which has its own limit.
     ```
  2. Add `specs/error-responses/spec.md` to the change. It is the full requirement with only that one scenario changed:
     ```
     # Spec Delta

     ## MODIFIED Requirements

     ### Requirement: Errors raised outside controllers use the same body
     Errors produced before a request reaches an endpoint SHALL use the same content type and body as errors from endpoints. This covers exactly: authentication, unknown routes and methods, paths rejected by the request firewall, body size, media type, unparseable bodies, and unexpected failures in filters. Requests that the servlet container rejects before the application sees them (malformed request line or headers) are out of scope.

     #### Scenario: Missing token
     - **WHEN** a request without a token reaches a protected path
     - **THEN** the response has content type `application/problem+json`, the code `UNAUTHENTICATED`, and exactly the fields `type`, `title`, `status`, `detail`, `code` and an empty `fieldErrors`

     #### Scenario: Wrong method
     - **WHEN** an authenticated client sends `DELETE /api/v1/users/me`
     - **THEN** the response is 404 `ROUTE_NOT_FOUND` with a problem-details body

     #### Scenario: Implicit HEAD and OPTIONS
     - **WHEN** an authenticated client sends `OPTIONS /api/v1/users/me` or `HEAD /api/v1/users/me`
     - **THEN** the response is 404 `ROUTE_NOT_FOUND`, because HEAD and OPTIONS count as wrong methods unless an endpoint declares them

     #### Scenario: Oversized body with Content-Length
     - **WHEN** an authenticated client sends a body with `Content-Length` 307200 to any `/api/v1` path other than `/api/v1/boards/import`, which has its own limit (`board-import-export`, "Import request size")
     - **THEN** the response is 413 `PAYLOAD_TOO_LARGE` with content type `application/problem+json` and exactly the fields `type`, `title`, `status`, `detail`, `code` and an empty `fieldErrors`

     #### Scenario: Oversized chunked JSON body
     - **WHEN** an authenticated client sends a 300 KB chunked body with content type `application/json` to an endpoint that reads a JSON body
     - **THEN** the response is 413 `PAYLOAD_TOO_LARGE` with a problem-details body

     #### Scenario: Rejected path
     - **WHEN** a client calls `GET /api/v1/users/me;x=1`
     - **THEN** the response is 404 `ROUTE_NOT_FOUND` with content type `application/problem+json`

     #### Scenario: Failure in a filter
     - **WHEN** a filter that runs before the endpoint throws an unexpected exception
     - **THEN** the response is 500 `INTERNAL_ERROR` with content type `application/problem+json` and exactly the documented fields
     ```
  3. The existing test (`RequestSizeLimitE2eTest`, "Content-Length 307200 is 413 on any API path") uses three other paths and stays valid. In the coverage section of tests.md, map the modified scenario to that test and A38, and list the new delta in S3 of slices.md.
- Upstream: no

### D3: The reader's `internal` `Imported...Dto` classes break an architecture rule
**Status:** applied
- Severity: major - the natural reading fails Konsist, and S2 never runs Konsist, so it surfaces in S3 after S2's pull request is open
- Location: design.md > Reading the file, step 1; tasks.md > 4.3, 4.4
- Current text: "Jackson reads the bytes into internal `Imported...Dto` classes that declare only the checked fields."
- Problem: The design puts both steps "inside `BoardFileReader`", which is in `api/validation`. `architecture-rules` ("DTOs are named and placed consistently") and `DtoTest` require every non-private class whose name ends in `Dto` to be in `api.dto`. Kotlin `internal` isn't private, and nested classes are checked too. The only check that sees this is `./gradlew konsist`. It isn't part of `./gradlew build`, CI only runs `./gradlew build`, and tasks.md runs Konsist only in 9.1 [S3].
- Failure scenario: The implementer adds `internal data class ImportedCardDto` next to the reader. S2's build and CI are green and its pull request is opened. Task 9.1 then fails, and the fix has to go back into S2 with a restack.
- Proposed fix:
  - design.md: "Jackson reads the bytes into `internal` data classes in `api/dto/ImportedBoardFileDtos.kt` (`ImportedBoardFileDto`, `ImportedBoardDto`, `ImportedLabelDto`, `ImportedColumnDto`, `ImportedCardDto`) that declare only the checked fields. They are in `api/dto` because Konsist allows non-private `...Dto` classes only there."
  - tasks.md 4.4: replace "Verify with all tests of 4.2 passing." with "Verify with all tests of 4.2 and `./gradlew konsist` passing."
  - Alternative: make the classes `private` in the reader's file.
- Upstream: no

### T4: The time-limit scenarios only say "fails", and the transfer-time promise has no scenario
**Status:** open
- Severity: minor - the generic handler probably gives the right status, but two explicit promises have no test.
- Location: specs/board-import-export/spec.md > Time limit for the database work (both scenarios); tests.md > C43, C44
- Current text: "**THEN** the import fails, and nothing from it is stored" and "**THEN** the export fails"
- Problem: The requirement promises 500 `INTERNAL_ERROR`. The scenarios, C43 and C44 accept any failure. "The time to receive the request and to send the response SHALL NOT count" has no scenario and no test. tests.md says HTTP can't trigger a changed time limit. An E2E class with its own properties could do it, at the cost of one more Spring context.
- Failure scenario: Someone later enforces the limit with a timeout around the whole request. A phone that uploads for 40 seconds gets a 500, which D7 rules out. C43 and C44 stay green.
- Proposed fix: In specs/board-import-export/spec.md, change the THEN lines to "the response is 500 `INTERNAL_ERROR`, and nothing from the import is stored" and "the response is 500 `INTERNAL_ERROR`". Add:
  ```
  #### Scenario: Slow upload
  - **WHEN** the limit is 1 second and a client takes 3 seconds to send a valid import request
  - **THEN** the response is 201
  ```
  In tests.md, add an E2E class with `cardigan.board.import-timeout-seconds=1`, `cardigan.board.export-timeout-seconds=1` and `cardigan.board.lock-timeout=20s` for these three cases. C43 and C44 can stay.
- Upstream: no
- Test sketch:
  - Level: integration (E2E)
  - Arrange and act: With a limit of 1 second, send F through a body stream that pauses for 3 seconds in the middle. Separately, import while a matched label is locked.
  - Passes when: The slow upload is 201. The blocked import is 500 `INTERNAL_ERROR` while the lock is still held.
  - Fails when: The limit covers the whole request, and the slow upload is 500.

### T5: No scenario for a label change that times out waiting for an import
**Status:** open
- Severity: minor - the existing label tests cover the same timeout with another lock holder, so a defect is unlikely.
- Location: specs/board-import-export/spec.md > An import holds its labels until it ends
- Current text: "Waits of the import and waits for the import SHALL be bounded by the configured lock timeout. A request that reaches it SHALL fail with 500 `INTERNAL_ERROR` and SHALL change nothing."
- Problem: "Locked label", A49 and C40 only test the import as the one waiting. The other direction, which D5 names as an accepted side effect, has no scenario. A48 and C41 only cover an import that ends in time.
- Failure scenario: The import's shared lock or the label update's lock timeout is changed later. A rename then hangs until the import's 30-second limit, and no test of this change notices.
- Proposed fix: In specs/board-import-export/spec.md, add:
  ```
  #### Scenario: Label change reaches the lock timeout
  - **WHEN** a label is renamed, recolored or deleted while an import that uses it runs longer than the configured lock timeout
  - **THEN** the label request fails with 500 `INTERNAL_ERROR` and changes nothing, and the import still succeeds
  ```
  In tests.md, add a module integration test that uses the paused import and a lock timeout of 300 ms.
- Upstream: no
- Test sketch:
  - Level: integration
  - Arrange and act: Pause an import after it resolved its labels, call the label update and the delete, then release the import.
  - Passes when: Both label calls fail while the import is still paused, the label is unchanged, and the import succeeds.
  - Fails when: The label request waits without a limit. It is then still running when the test's `get` limit is reached.

### T6: Two sentences of "Import request size" can't be checked as written
**Status:** open
- Severity: minor - the important size results have exact scenarios.
- Location: specs/board-import-export/spec.md > Import request size
- Current text: "The backend SHALL stop parsing once a limit is passed. A client that sends a rejected body of up to 10 MB SHALL receive the 413 response, not a closed connection."
- Problem: When the server stops parsing isn't visible in any response, and no planned test covers it. "10 MB" has no byte value, although every other limit here does. D9 applies to every path, but this requirement only covers the import. A36 tests `POST /api/v1/boards` with D9 as its only source.
- Failure scenario: One tester uses 10,000,000 bytes and another 10,485,760. A setting of 10,000,000 passes the first test and fails the second. An implementation that buffers the whole body before rejecting it passes every test despite the first sentence.
- Proposed fix: In specs/board-import-export/spec.md, replace the two sentences with: "A client that sends a rejected body of up to 10,485,760 bytes SHALL receive the 413 response, not a closed connection. This applies to every path." The early stop is already described in design.md > Request flow of an import, step 3. Add:
  ```
  #### Scenario: Oversized body to another endpoint
  - **WHEN** an authenticated client sends 6 MB of JSON to `POST /api/v1/boards`
  - **THEN** the client receives the response 413 `PAYLOAD_TOO_LARGE` with a problem-details body
  ```
- Upstream: no
- Test sketch:
  - Level: integration (E2E)
  - Arrange and act: A36 as planned: send an import request of 10,485,760 bytes and 6 MB of JSON to `POST /api/v1/boards`, then read the response.
  - Passes when: Both return 413 with a problem body.
  - Fails when: `max-swallow-size` keeps its 2 MB default, and the client sees a connection error.

### T7: The log promises are vaguer than the decisions behind them
**Status:** open
- Severity: minor - the component tests pin the details, but only from design.md.
- Location: specs/board-import-export/spec.md > Rejected files are logged without their content > Wrong type; Broken multipart bodies (requirement text)
- Current text: "one INFO entry contains `board.columns[0].cards[2].number` and does not contain `zq9x`" and "SHALL NOT be logged as an unexpected failure"
- Problem: The "Wrong type" scenario doesn't name the rule, so an entry without any rule passes it, and so does A43. D13 (`null` is logged as `REQUIRED`) isn't in the spec at all. "Logged as an unexpected failure" has no definition a test can use. A40 and A41 read it as "no `ERROR` line".
- Failure scenario: After archiving, only the spec remains. Someone changes the reader so that `null` is logged as `WRONG_TYPE`. The spec doesn't show that this breaks a decision.
- Proposed fix: In specs/board-import-export/spec.md, change the first text to "one INFO entry contains `board.columns[0].cards[2].number` and `WRONG_TYPE` and does not contain `zq9x`". Change the second to "SHALL NOT produce a log entry at level ERROR". Add:
  ```
  #### Scenario: Null value
  - **WHEN** the first card of the first column has `"description": null`
  - **THEN** one INFO entry contains `board.columns[0].cards[0].description` and `REQUIRED`
  ```
  In tests.md, let A43 also assert `WRONG_TYPE` in its first case. C11 already covers the null case.
- Upstream: no
- Test sketch:
  - Level: integration (E2E with captured output), plus the existing unit tests C10 and C11
  - Arrange and act: Import F with `"number": "zq9x"` on the third card, and F with `"description": null`.
  - Passes when: One INFO line each has the path and the named rule.
  - Fails when: The handler logs only the path, or the reader reports `null` as `WRONG_TYPE`.

### S5: A percent-encoded import path skips the multipart resolver
**Status:** open
- Severity: minor - only signed-in users can do it, and Tomcat's size limits still apply
- Location: design.md > Public surface (`PathMultipartResolver`)
- Current text: "Parses multipart/form-data only for POST requests to exactly one of the paths."
- Problem: Spring MVC and the security chain match the decoded path. If the resolver compares the raw `requestURI`, as `RequestSizeLimitFilter` does, a path with one percent-encoded letter still reaches `importBoard`, but without the resolver. The controller's `getPart` call then parses the body itself, and its errors are servlet exceptions, not `MultipartException`.
- Failure scenario: a user sends broken or oversized bodies to the encoded path. Each one is a 500 with a logged stack trace instead of 400 or 413, which breaks "Broken multipart bodies" and lets one client flood the error log.
- Proposed fix:
  - In design.md, add: "The resolver compares the decoded path, as Spring MVC's handler mapping does, so every request that reaches `importBoard` has gone through it."
  - In C03 of tests.md, add to the true cases: "and for the path with one percent-encoded letter".
- Upstream: no

### S6: The logged path can contain field names chosen by the uploader
**Status:** open
- Severity: minor - it depends on how the path is built, but nothing in the plan rules it out
- Location: spec.md > Rejected files are logged without their content
- Current text: "The entry SHALL NOT contain any value from the file."
- Problem: a field name isn't a value. When the parser fails inside an unknown field, the JSON path from the parser context contains that field's name, which is free text of any length and may have line breaks. C09 asserts the path only for its first three cases, which leaves out the nested unknown field.
- Failure scenario: a file has an unknown field whose name holds a line break and a fake log line, with too deep nesting inside. If the implementation logs the parser's path, the attacker writes forged entries into the log.
- Proposed fix:
  - In spec.md, replace the quoted sentence with: "The entry SHALL NOT contain any value or any unknown field name from the file. Its path SHALL consist only of `$`, field names of the export format and array indexes."
  - In design.md, "Reading the file", add: "For `NOT_JSON` the path is always `$`."
  - In C09 of tests.md, replace "the path is `$` for the first three" with "the path is always `$`", and add a case with an unknown field name that contains a line break and a marker.
- Upstream: no

### S8: The accepted risk of unlimited imports leaves out the connection pool
**Status:** open
- Severity: minor - the decision itself is settled, only its recorded consequence is incomplete
- Location: design.md > Risks / Trade-offs, first entry
- Current text: "[No limit on simultaneous imports, and each holds its file and parsed content in memory] → Accepted in D12."
- Problem: each import also holds a database connection while it writes or waits for a lock. `dev` has 5 connections and `prod` uses the pool's default of 10.
- Failure scenario: one user sends a dozen imports of the same large file. One writes, the others wait up to 5 seconds each for the same key with a connection open, and login and every other request wait for a free connection. An operator who reads the risk list would look only at memory.
- Proposed fix: in design.md, replace the entry with: "[No limit on simultaneous imports. Each holds its file and parsed content in memory, and a database connection while it writes or waits for a lock, so about ten at once can use up the connection pool and slow down every other request] → The missing limit is accepted in D12. The lock timeout and the 30-second limit bound how long each one holds its connection."
- Upstream: no

### A3: The batch size is assumed to be in the test context, but no task puts it there
**Status:** rejected. The user chose D4's fix for the same defect
*In conflict with D4, see "Conflicts between reviewers".*
- Severity: minor - the E2E tests run with the real `application.yaml` and cover the main paths. Only the stated safeguard is missing.
- Location: `design.md` > Risks / Trade-offs. Also `tasks.md` > 5.4.
- Current text: "The existing persistence tests cover it once the setting is in the test context, and the E2E tests run with the real `application.yaml`."
- Assumption: the `:board` and `:user` persistence tests run with `hibernate.jdbc.batch_size=100`.
- Problem: these tests read the shared `application-test.yaml` from the `:common` test fixtures, not the `application.yaml` of `:app`. Task 5.4 only changes `application.yaml`, and "Changes to existing test code" in `tests.md` doesn't mention the test config. Only C46 sets the batch size, for itself.
- Failure scenario: batching changes how a failed write surfaces. It then arrives as a `BatchUpdateException`, and the adapters read the constraint name out of the exception chain to answer 409. The existing persistence tests for these clashes keep running without batching, so they no longer test what production does. C34 also tests the bulk insert without batches.
- Proposed fix: in `tasks.md`, add to 5.4:

  > Set `spring.jpa.properties.hibernate.jdbc.batch_size: 100` in `application-test.yaml` of the `:common` test fixtures as well, so that the persistence and module tests write like production. Verify that the existing tests of `:board` and `:user` still pass.

  In `design.md`, replace the quoted sentence with:

  > `application-test.yaml` gets the same batch size, so the existing persistence tests cover it, and the E2E tests run with the real `application.yaml`.
- Upstream: no

### D4: The batch-size mitigation relies on a test setting that no artifact adds
**Status:** applied
*In conflict with A3, see "Conflicts between reviewers".*
- Severity: minor - the E2E tests and C46 do run with batching, but the adapter test for the new bulk insert doesn't
- Location: design.md > Risks / Trade-offs (batch size); tests.md > C34
- Current text: "The existing persistence tests cover it once the setting is in the test context, and the E2E tests run with the real `application.yaml`."
- Problem: No task puts `hibernate.jdbc.batch_size` into the test context. `:board` tests only load `application-test.yaml` from the `:common` test fixtures, not `:app`'s `application.yaml`. So the persistence tests, C34 included, run without JDBC batching. Adding it to `application-test.yaml` would cause another problem: that profile file overrides `application.yaml` in `:app`, so C05 would pass even if the real setting were missing.
- Failure scenario: C34 is meant to prove that `insertAll` works across batches, but it passes with single-row inserts. The stated mitigation doesn't exist.
- Proposed fix:
  - design.md: replace the sentence with "C34 and C46 set the batch size themselves, and the E2E tests run with the real `application.yaml`. It isn't put into `application-test.yaml`, because that file overrides `application.yaml` in `:app` and C05 could no longer notice a missing setting."
  - tests.md C34: change the Level line to "persistence with `spring.jpa.properties.hibernate.jdbc.batch_size=100`, parameterized: 1,000, 1,001 and 2,001 cards".
- Upstream: no

### D5: `insertAll` needs a stated insert order, or batching has no effect
**Status:** open
- Severity: minor - C46 would catch it, but the design hides the condition and the obvious quick fix contradicts it
- Location: design.md > Storing an import, the bullet on `insertAll`
- Current text: "`insertAll` persists the existing entities and flushes and clears the persistence context every 1,000 cards, so memory stays flat. With new IDs and `persist` there is no select per row. `hibernate.jdbc.batch_size` is 100."
- Problem: Hibernate starts a new JDBC batch whenever the entity type changes. `hibernate.order_inserts` is off by default and the design doesn't set it. Persisting a card and then its links, as `JpaCardRepository.save` does today, gives batches of one or a few rows for labeled cards.
- Failure scenario: The implementer follows the existing `save` pattern. C46 fails, and they turn on `order_inserts` for the whole app. That changes statement order everywhere and contradicts the risk section ("The order of statements within a flush stays the same").
- Proposed fix: add to the bullet: "Within each block of 1,000, all cards are persisted first and their label links after them. Hibernate ends a batch when the entity type changes, and `hibernate.order_inserts` stays off, because it would reorder the writes of the whole app."
- Upstream: no

### D6: `AGENTS.md` isn't updated for two new deviations from its placement rules
**Status:** open
- Severity: minor - documentation only, but `AGENTS.md` is the instruction file every later change follows
- Location: tasks.md > 7.5; design.md > Public surface (`BoardFileReader`) and Time limits
- Current text: "Update `AGENTS.md`: the import endpoint in "Current state", and the rule that multipart is parsed only for the paths in `cardigan.web.multipart-paths`, which also need a size limit of their own."
- Problem: `AGENTS.md` says `api/validation/` holds "custom Bean Validation constraints used only by this module", but this change puts a JSON parser component there. It also says every config value is a `@ConfigurationProperties` value, but the two time limits are read as `@Transactional` placeholders. The design explains the second deviation, but the first only by its package choice. No task records either one in `AGENTS.md`.
- Failure scenario: A later change moves `BoardFileReader`, or moves the timeouts into `BoardProperties`, where the annotation can't read them.
- Proposed fix: append to task 7.5: "Also extend the `api/validation/` line of the module tree to 'custom Bean Validation constraints and file readers used only by this module (`BoardFileReader`)', and the 'A config value' row with 'Exception: a `@Transactional` timeout is a placeholder with a default, because an annotation can't read a properties class'." In design.md, after the `BoardFileReader` code block, add: "`BoardFileReader` is in `api` because it reads a wire format with Jackson, and in `validation` because checking untrusted input is most of its work. `domain` and `service` only see `BoardImport`."
- Upstream: no

## Security analysis

### Trust boundaries

#### Boundary: export of a board by ID
- Attacker position: signed-in user B who knows or guesses user A's board ID
- Attack path: request the export with A's ID, or with malformed forms of it
- What they gain: A's complete board
- What stops it: "Only the owner can export a board". The lookup takes the owner from the token, every miss gives the same 404, and A06 and C33 test it. The file only holds labels carried by the owner's cards. The file name is safe in a header because keys are `A`-`Z` only.

#### Boundary: authentication in front of the import
- Attacker position: anonymous client, or a web page trying a cross-site form post
- Attack path: send a large multipart body without a token, or use the victim's browser
- What they gain: parsing cost, or a board in the victim's account
- What stops it: 401 comes before the size check and multipart parsing (A08). Access tokens travel only in the `Authorization` header, so a cross-site form has no credentials. The 10 MB swallow limit is accepted in D9.

#### Boundary: body limits of all other endpoints
- Attacker position: anonymous client calling public `POST /api/v1/auth/login`
- Attack path: send a chunked form-encoded body, which never passes through the counting stream
- What they gain: several megabytes buffered and decoded per request, without a token or rate limit
- What stops it: nothing. The spec promises 262,144 bytes, but the design raises the limit that applies here. See S2.

#### Boundary: multipart parsing on the import path
- Attacker position: signed-in user
- Attack path: oversized files, chunked bodies, many parts, long part headers, broken bodies, or a percent-encoded spelling of the path
- What they gain: memory use, or 500s with stack traces
- What stops it: Tomcat's file, request, part-count and part-header limits, tested by A33-A36, A40 and A41. The percent-encoded path is open. See S5.

#### Boundary: content of the uploaded file and the `key` part
- Attacker position: signed-in user (registration is open)
- Attack path: a file within every byte limit, shaped so that parsing or text normalization costs far more than its size suggests
- What they gain: CPU or heap exhaustion for all users
- What stops it: nesting and long numbers are covered by "Unusual but readable files". Text normalization (S1) and entries beyond the item limits (S4) are not.

#### Boundary: matching labels by name
- Attacker position: signed-in user importing a file with label names other users have
- Attack path: try to attach, recolor or detect another user's labels
- What they gain: cross-account data
- What stops it: lookup and insert are scoped to the owner, and the unique constraint is per owner. C30, C35 and C36 test this with a second owner.

#### Boundary: file content and user data into logs
- Attacker position: someone with log access, or a user who shapes what is logged
- Attack path: cause a rejected file or a failing database write
- What they gain: private text or credentials hashes, or forged log lines
- What stops it: "Rejected files are logged without their content" covers values in rejected files. Failing batched writes (S3) and unknown field names (S6) are not covered.

#### Boundary: database locks and connections
- Attacker position: signed-in user sending many imports at once
- Attack path: imports that wait for each other on the same key or labels, each holding a connection
- What they gain: slower or failing requests for everyone
- What stops it: each wait is bounded by the lock timeout and each import by 30 seconds. The number of simultaneous imports is deliberately unlimited (D12), but the recorded side effect is only memory. See S8.

### Test versus production

#### Invariant: Multipart is parsed only for the import / other endpoints keep 262,144 bytes
- What a test would do: A37 sends a small multipart body, A38 sends JSON with one byte too many, C03 and C06 check the resolver
- What differs in production: attackers pick other content types and chunked encoding
- How it fails: chunked form data to a JSON endpoint is buffered up to Tomcat's form limit and then answered with 415. The tests see the right status for other bodies and stay green.
- What would close the gap: S2

#### Invariant: Import request size
- What a test would do: exact sizes over real HTTP, with `Content-Length` and chunked (A33-A36)
- What differs in production: a proxy may have its own limits
- How it fails: no realistic gap. The tests use the real Tomcat and the real `application.yaml`, and a stricter proxy only rejects earlier.
- What would close the gap: nothing needed

#### Invariant: Import validates untrusted content cheaply before any transaction
- What a test would do: A30 uses a normal file at the item limits; C13 uses text just over a length limit
- What differs in production: the file is built for worst-case cost
- How it fails: normalization and object building run before any limit applies, and the 30-second limit covers database work only
- What would close the gap: S1 and S4

#### Invariant: Rejected files are logged without their content
- What a test would do: A42, A43 and C01 search captured output for a marker in known fields
- What differs in production: unknown field names are attacker text, and valid files can fail while being stored
- How it fails: the marker is never an unknown field name, and no test makes a real database batch fail
- What would close the gap: S3 and S6

#### Invariant: Failed imports store nothing
- What a test would do: C38 makes adapters throw after partial writes against a real Postgres and compares row counts
- What differs in production: the failure comes from the database or a dropped connection
- How it fails: no realistic gap. Everything is in one transaction, and Postgres discards it in both cases.
- What would close the gap: nothing needed

#### Invariant: Two imports with the same key give one 409
- What a test would do: A44 races two imports of a board named `Roadmap`
- What differs in production: board names are free text, and batched inserts put that text into the exception message the constraint name is read from
- How it fails: a name containing the driver's wording for a constraint is read as the constraint name, so the loser gets 500 instead of 409
- What would close the gap: S3

#### Invariant: Time limit for the database work
- What a test would do: C43 and C44 set 1 second and connect directly to a Testcontainers Postgres
- What differs in production: the connection goes through the Supabase pooler
- How it fails: pgjdbc enforces the limit with a client-side timer that sends a separate cancel request. If the pooler doesn't pass it on, the statement keeps running.
- What would close the gap: A2 / S7

#### Invariant: Labels stay locked until the import ends
- What a test would do: A48-A50 and C40-C42 use real row locks in Postgres
- What differs in production: the pooler, but in session mode, so `SET LOCAL` and row locks behave the same
- How it fails: no realistic gap
- What would close the gap: nothing needed

#### Invariant: Uploaded data is not written to disk
- What a test would do: C05 reads the real multipart settings and checks that the threshold covers the whole request
- What differs in production: nothing relevant, because no profile overrides these values
- How it fails: no realistic gap
- What would close the gap: nothing needed

## Assumptions safe to leave implicit

| Assumption | Where it is implied | Why it is safe |
|---|---|---|
| The clock gives whole milliseconds, so the 201 body equals a later `GET` | Import endpoint; design "Return the board built from these objects, without reading it again" | The `Clock` bean ticks in whole milliseconds, and `MutableClock` truncates to them. A10 compares both bodies. |
| Size errors can be told apart from broken bodies | Design, steps 3 and 5 of the request flow | Spring decides by the text of Tomcat's exception message. I checked Tomcat 11.0.24: the upload messages are hard-coded in English, so the server's locale doesn't matter. A33-A36 would fail after an upgrade that changes them. |
| Tomcat's temporary folder exists, although nothing is written to it | Parts of an import request | Tomcat checks the folder before parsing. Spring Boot sets `createUploadTargets`, so a deleted folder is created again. |
| Nothing reads request parameters on other endpoints, which would make Tomcat parse a multipart body past the 256 KB filter | Multipart is parsed only for the import | No production code calls `getParameter`, the form content filter is off, and the bearer token resolver has both parameter options off by default. |
| An encoded spelling of the import path gets the import's limits | `PathMultipartResolver`, `max-request-body-size-per-path` | Both compare the decoded path, as Spring MVC does. `%69mport` is the same endpoint, so it gets the same 5 MB file limit and the same errors. `BoardImportEncodedPathAdversaryE2eTest` covers it. |
| The file is UTF-8 | Unusual but readable files | The design lets Jackson read the bytes, and Jackson detects the encoding. A UTF-16 file is imported with correct text or is a 422, never a 500. |
| The web client can read the file name in `Content-Disposition` | Export endpoint | Shared `api-conventions` ("Same-origin only") rules out cross-origin calls, so no header has to be exposed. |
| The access token stays valid during a slow upload | Import endpoint | The security chain checks the token before the body is read, and nothing checks it again. |
| The client receives the 201 | Import endpoint | If the response is lost, a retry with the same key is 409, so it can't create a second board. The user sees the first one in the list. |
| `READ_COMMITTED` is in effect | Design, Storing an import | The design names it, and it is the Postgres default. C39 fails with a stricter level. |
| A database connection is free when the transaction starts | Time limit for the database work | If the pool is used up, the request fails with a 500 like on every other endpoint, and an import has stored nothing. Simultaneous imports are unlimited by D12. |
| Card numbers don't go past 1,000,000,000 | Next card number | Only a file that already uses the highest number gets there. The board keeps working. Only a re-import of its export would be a 422. |
| A proxy in front accepts 5 MB bodies | Import request size | Required by shared `board-export-format`, and the proposal assigns it to the deployment. |

## New abstractions

References to D3, D5, D6 and D2 in this table are findings; D10 is a decision.

| Abstraction | Verdict |
|---|---|
| `InvalidExportFileException` (`:common`) | Fine as is. The central handler needs a base type for the 422, and no existing exception fits. |
| `PathMultipartResolver` | Fine as is. Spring's resolver accepts multipart on every path. I checked the Boot 4.1.1 source: its own bean backs off. |
| `WebProperties.multipartPaths` | Fine as is. It must be kept in step with the per-path size limit, which task 7.5 documents. |
| `CardiganOpenApiCustomizer` extension for `@Operation(requestBody)` | Fine as is. It is a general rule in the right place. |
| `BoardExport` | Fine as is. It pairs content with one timestamp, so file name and `exportedAt` can't differ. |
| `BoardImport`, `ImportedLabel`, `ImportedColumn`, `ImportedCard` | Fine as is. The existing models need IDs and positions, which a file doesn't have. |
| `BoardFileDto` family | Fine as is. The existing `BoardDto` carries IDs and positions, which the file must not have. |
| Internal `Imported...Dto` classes | Keep, but fix the placement (D3). |
| `ImportBoardRequest` with servlet `Part` | Fine as is. The design says why `MultipartFile` doesn't work. |
| `BoardFileReader` with its own `JsonMapper` | Keep and document the package (D6). The app mapper has similar strict settings, but the design gives a reason for a separate one. |
| `BoardExportService` | Fine as is. It carries the time limit and the snapshot transaction around `BoardService.get`. |
| `BoardImportService` | Fine as is. `BoardService.create` always adds default columns. |
| `BoardFileController` | Fine as is. |
| `insertAll` on column and card repositories | Keep (D10). Add the insert order (D5). |
| `lockAllByNameKeysAndOwnerId`, `insertAllUnlessNameUsed` | Fine as is. The existing lookups work by ID, and `save` raises a unique violation that aborts the transaction. |
| `BoardRepository.limitLockWaits()` | Fine as is. It exposes the existing infra helper `EntityManager.limitLockWait`, and the design explains the import without labels. See D2 for the other direction. |
| Length constants next to the domain models | Fine as is. Same pattern as `BOARD_KEY_MIN_LENGTH` and `BOARD_KEY_MAX_LENGTH`. |
| `cardigan.board.import-timeout-seconds`, `export-timeout-seconds` | Keep. The design documents the reason, `AGENTS.md` doesn't yet (D6). |

## Coverage
- Artifacts reviewed: proposal.md, specs/board-import-export/spec.md, design.md, tasks.md, tests.md, slices.md, with decisions.md as the record of settled choices
- Missing artifacts: none
- Testability: all 19 requirements and 65 scenarios checked against the 55 acceptance and 47 component tests; 8 requirements flagged
- Security: 8 boundaries and 9 invariants examined
- Hidden assumptions: 3 must-specify, 13 safe to leave implicit. Not applicable: device permissions, battery, feature flags, daylight saving, migration of existing data, old and new versions running together
- Design contract: code mode. All change artifacts, AGENTS.md, the affected main and shared specs, `:board`, `:common` and `:app` code, Konsist and CI setup, and library sources were checked
- Reviewers that did not complete: none
- Findings dropped because their evidence did not exist: 0
- Findings dropped because they challenged decisions.md: 0
- Not verified by anyone: nothing was run. The timings in S1 and heap sizes in S4 are estimates from source code. Whether the Supabase pooler forwards cancel requests (A2 / S7) needs a live check.
- Checked again while merging: the existence of the quoted artifact texts, the cited project code, and the library behavior behind S2, S3 and A2 / S7 (Spring 7.0.9, Hibernate 7.4.5, pgjdbc 42.7.13)

## Applied changes
- Files changed: proposal.md, design.md, tasks.md, specs/board-import-export/spec.md, tests.md, slices.md
- File added: specs/error-responses/spec.md
- Tests added: A56-A61 and C48-C51. C34 now sets the batch size. The new test IDs are in tasks.md and slices.md.
- Stale non-standard artifacts the user chose not to update: none
- Contradictions with decisions.md: none. The 413 for more than 50 parts is not recorded there, only the one for oversized parts (D15).
- Accepted risks: none
- Still open: the minor findings T4, T5, T6, T7, S5, S6, S8, D5 and D6
- The new wording itself has not been reviewed.
