# Design

## Context

See `proposal.md` for motivation. What shapes the approach:

- Multipart is off (`spring.servlet.multipart.enabled: false`). Tomcat parses parts from its own buffer, so `RequestSizeLimitFilter` never counts those bytes. `RequestSizeLimitE2eTest` pins that no `MultipartResolver` exists.
- `cardigan.web.max-request-body-size-per-path` sets higher limits for exact paths.
- `BoardService.create` always adds default columns, and `JpaCardRepository.save` runs a label query per card, so an import needs its own service and bulk inserts.
- Writers lock labels before boards (`CardService`, `LabelService`).
- `ErrorCode.INVALID_EXPORT_FILE` exists, but no exception maps to it.

## Goals / Non-Goals

**Goals:**
- Reject bad input as early and cheaply as possible: size, then parts, then file content, and only then open a transaction.
- A number of database round trips that doesn't grow with every card.
- No new exception handler in `:board` and no Spring or Jackson in `domain`.

**Non-Goals:**
- Streaming the export. The board is loaded into memory like in `getBoard`.
- Supporting several format versions. Version 1 is checked in one place, which is enough until there is a second one.

## Decisions

### Request flow of an import

1. The security chain answers 401.
2. `RequestSizeLimitFilter` answers 413 when `Content-Length` is over 5,308,416 bytes (5 MB + 64 KB), the limit configured for the path.
3. `PathMultipartResolver` lets Tomcat parse the parts. `max-request-size` and `max-file-size` give 413, a broken body 400 `MALFORMED_REQUEST`. Tomcat's parser stops at the closing boundary, so without a `Content-Length` its limit misses bytes after it. `RequestSizeLimitFilter` therefore reads the rest of the body after parsing and answers 413 once the whole body is over the path's limit.
4. The mapping consumes only `multipart/form-data`, otherwise 415.
5. The controller reads the parts into `ImportBoardRequest` and runs `RequestValidator.validate` (400).
6. `BoardFileReader` turns the bytes into a validated `BoardImport` (422). No transaction is open yet.
7. `BoardImportService` stores it in one transaction (409, 500).

*Alternative*: parse multipart ourselves from the already limited stream. It needs a library or our own parser, and Tomcat's limits do the same job.

### Public surface

New unless marked otherwise.

**`:common`**

```kotlin
// domain/exception/BaseExceptions.kt. Answered with 422 INVALID_EXPORT_FILE and empty fieldErrors.
open class InvalidExportFileException(val path: String, val rule: String) : RuntimeException(...)

// api/web. Parses multipart/form-data only for POST requests to exactly one of the paths. Compares the decoded path.
class PathMultipartResolver(paths: Set<String>) : StandardServletMultipartResolver()

// api/web. Tomcat valve that exposes how many body bytes Tomcat has read, as a LongSupplier in a request attribute.
class BodyBytesReadValve : ValveBase(true)

// changed: WebProperties gets a last parameter
val multipartPaths: Set<String> = emptySet()      // cardigan.web.multipart-paths
```

- `CommonExceptionHandler` maps `InvalidExportFileException` to `INVALID_EXPORT_FILE` and logs `path` and `rule` in one INFO entry. It maps `MultipartException` to `MALFORMED_REQUEST` without an error log. `MaxUploadSizeExceededException` already becomes 413 through Spring's base class.
- `RequestSizeLimitFilter` calls `getInputStream()` on the container's request before it passes it on, for every path that isn't in `cardigan.web.multipart-paths`. Tomcat then never parses a form or multipart body through `getParameter...`, so every read goes through the counted stream.
- On a multipart path, the filter's request wrapper reads what Tomcat left unread in `getParts()` and checks the total from `BodyBytesReadValve` against the limit. The servlet API doesn't tell how much the parser has read.
- The filter and the resolver compare the decoded path, as Spring MVC does. An encoded spelling such as `/api/v1/boards/%69mport` reaches `importBoard`, so it gets the same limits and errors.
- The resolver bean is named `multipartResolver`, because `DispatcherServlet` looks it up by name. Spring Boot's own one backs off.
- `CardiganOpenApiCustomizer` also treats a class as a request DTO when it's the `schema.implementation` of the `requestBody` in a handler's `@Operation`. Until now it only looked at `@RequestBody` parameters.

**`:board` `domain/model/BoardFile.kt`**

```kotlin
data class BoardExport(val content: BoardWithColumns, val exportedAt: Instant)

/** The normalized, valid content of an export file. */
data class BoardImport(val name: String, val key: String, val labels: List<ImportedLabel>, val columns: List<ImportedColumn>)
data class ImportedLabel(val name: String, val color: LabelColor) { val nameKey: String }   // foldCase(name)
data class ImportedColumn(val name: String, val cards: List<ImportedCard>)
data class ImportedCard(val number: Int, val title: String, val description: String, val labelKeys: Set<String>)
```

`labelKeys` holds case-folded names that all exist in `BoardImport.labels`.

The length limits that are literals in the request DTOs today become constants next to the domain models (`BOARD_NAME_MAX_LENGTH`, `COLUMN_NAME_MAX_LENGTH`, `CARD_TITLE_MAX_LENGTH`, `CARD_DESCRIPTION_MAX_LENGTH`, `LABEL_NAME_MAX_LENGTH`), used by the DTOs and the file reader, so the two can't drift apart.

**`:board` `domain/repository`**

```kotlin
// added to ColumnRepository and CardRepository. All items are new; cards include their label sets.
fun insertAll(columns: List<Column>)
fun insertAll(cards: List<Card>)

// added to LabelRepository
/** The owner's labels with one of the name keys. Takes a shared lock until the transaction ends. */
fun lockAllByNameKeysAndOwnerId(nameKeys: Set<String>, ownerId: UUID): List<Label>
/** Inserts the labels and silently skips those whose name key the owner already uses. */
fun insertAllUnlessNameUsed(labels: List<Label>)
/** Takes back the last insertAllUnlessNameUsed of the transaction. Requests that wait for one of the names go on. */
fun undoInsertAll(labels: List<Label>)
```

`undoInsertAll` has a default body that deletes the labels, which is enough for the fakes. The JPA adapter rolls back to a savepoint instead, because a delete would keep others waiting until the transaction ends.

All five do nothing for empty input.

```kotlin
// added to BoardRepository
/** Bounds every later lock wait of the current transaction by the configured lock timeout. */
fun limitLockWaits()
```

An import calls it first. Without it, an import without labels would wait without a lock timeout for another request that is creating a board with the same key. `BoardService.create` keeps its behavior. The same goes for `LabelService.create`. Both can wait for an import that is storing the same key or name, at most until the import's own time limit ends it.

**`:board` `service`**

```kotlin
class BoardExportService(boardService: BoardService, clock: Clock) {
    fun export(ownerId: UUID, boardId: UUID): BoardExport          // BoardNotFoundException
}
class BoardImportService(
    boardRepository: BoardRepository, columnRepository: ColumnRepository,
    cardRepository: CardRepository, labelRepository: LabelRepository, clock: Clock,
) {
    fun importBoard(ownerId: UUID, file: BoardImport): BoardWithColumns   // BoardKeyAlreadyUsedException
}
```

**`:board` `api`**

```kotlin
// dto
data class ImportBoardRequest(@Required val file: Part?, @ValidBoardKey val key: String?)
data class BoardFileDto(val format: String, val formatVersion: Int, val exportedAt: Instant, val board: BoardFileBoardDto)
data class BoardFileBoardDto(val name: String, val key: String, val labels: List<BoardFileLabelDto>, val columns: List<BoardFileColumnDto>)
data class BoardFileLabelDto(val name: String, val color: LabelColorDto)
data class BoardFileColumnDto(val name: String, val cards: List<BoardFileCardDto>)
data class BoardFileCardDto(val number: Int, val title: String, val description: String,
                            val labels: List<String>, val createdAt: Instant, val updatedAt: Instant)

// mapper/BoardFileMappers.kt
fun BoardExport.toBoardFileDto(): BoardFileDto
fun BoardExport.toFileName(): String                               // CRD-2026-11-04.json
fun HttpServletRequest.toImportBoardRequest(): ImportBoardRequest

// validation
@Component
class BoardFileReader() {
    /** [key] is the normalized key part, or null to use the file's key. Throws InvalidExportFileException. */
    fun read(content: ByteArray, key: String?): BoardImport
}

// controller, tag Boards
class BoardFileController(exportService, importService, boardFileReader, requestValidator)
```

`ImportBoardRequest` uses the servlet `Part`, not Spring's `MultipartFile`. Spring only treats a part as a file when it has a file name, and the shared spec says to ignore that name. `getPart` also returns the first of several parts and never looks at the query string.

### Reading the file

Three steps inside `BoardFileReader`:

1. A first pass over the tokens (`findOverriddenFields`) finds every field that is sent again later in the same object. Only the rest of the file shows that. It also rejects an empty file, syntax errors and content after the JSON value, so a syntax error anywhere in the file wins over a wrong type. `LastFieldsParser` then leaves those fields out of the second pass, so nothing in them is bound or checked. Only the names of declared fields are tracked, so a file full of unknown fields takes no memory.
2. Jackson reads the bytes into `internal` data classes in `api/dto/ImportedBoardFileDtos.kt` (`ImportedBoardFileDto`, `ImportedBoardDto`, `ImportedLabelDto`, `ImportedColumnDto`, `ImportedCardDto`) that declare only the checked fields. They are in `api/dto` because Konsist allows non-private `...Dto` classes only there. Unknown fields and the ignored timestamps are skipped without building objects for them. The reader has its own strict `JsonMapper` (Kotlin module, no scalar coercion, no floats as integers), so it doesn't depend on the app's mapper. Numbers are `BigInteger`, array entries are nullable, and `board.key` is untyped because it's only checked when there is no `key` part. It is kept only when it is a string; for any other value only its JSON type is remembered.

   The reader keeps at most 201 columns, 20,001 cards over all columns and 501 labels. Further entries are skipped without building objects, which is enough for the item limit check to fail. Their types aren't checked. When a field is sent twice, only the last one counts, so the first one can't use up the limits or fail the file with a wrong type (D14).
3. A walk in document order normalizes and checks every value with `normalizeText`, `checkText`, `normalizeBoardKey`, `checkBoardKey` and `foldCase`, and builds the `BoardImport`. It throws at the first violation.

Before a text from the file or the `key` part reaches `normalizeText`, every run of code points with a non-zero canonical combining class is sorted by that class with a stable sort (`UCharacter.getCombiningClass` from ICU4J). The result is canonically equivalent, so the normalized text is the same, but the JDK's normalizer no longer needs its quadratic reordering. U+0F73, U+0F75 and U+0F81 have the class 0 but decompose into marks, so they are replaced by their canonical decomposition before the runs are determined. ICU4J knows newer Unicode versions than the JDK. A mark the JDK doesn't know counts as class 0 and keeps its place, because the JDK's normalizer doesn't reorder around it either. The sort lives in `:board` `domain/text` and is also used by `normalizeBoardKey`.

Order of the checks: JSON and types, `format`, `formatVersion`, item limits (columns, cards, labels), board name and key, labels, then columns with their cards. The link limit is counted during the walk.

`rule` is one of `NOT_JSON`, `WRONG_TYPE`, `UNSUPPORTED_FORMAT`, `UNSUPPORTED_VERSION`, `TOO_MANY_COLUMNS`, `TOO_MANY_CARDS`, `TOO_MANY_LABELS`, `TOO_MANY_CARD_LABELS`, `DUPLICATE_LABEL`, `UNDECLARED_LABEL`, `DUPLICATE_NUMBER`, or a `FieldErrorCode` name. Missing and `null` values are `REQUIRED`, also array entries and a file that is just `null`. The exception is `description`: a missing one is the empty string, and only `null` is `REQUIRED`. Everything the parser refuses, its own size and nesting limits included, is `NOT_JSON` with the path `$`. `path` looks like `board.columns[1].cards[0].title` and is `$` for the whole file. Item limits name the array, with `board.columns` for the card and link limits.

*Alternatives*: a `JsonNode` tree gives full control over paths, but a crafted 5 MB file becomes millions of nodes. Bean Validation collects all violations, while the shared spec wants the first one.

### Storing an import

One `READ_COMMITTED` transaction. It has to see labels that other requests commit while it runs.

1. Call `limitLockWaits()` and take `now` once from the clock.
2. Throw `BoardKeyAlreadyUsedException` if the key is used.
3. Resolve labels. Lock the owner's labels for all name keys of the file, then call `insertAllUnlessNameUsed` for the missing ones. If all of them were inserted, or none was missing, go on. Otherwise another request took one of the names meanwhile: call `undoInsertAll` and start this step again, which finds that label, or inserts it if it was deleted in between.
4. Save the board with `lastCardNumber` set to the highest number in the file, or 0. A key taken concurrently fails here.
5. `insertAll` columns, then cards with their labels.
6. Return the board built from these objects, without reading it again.

- Labels come before the board, as everywhere else. Locks are taken in ID order and inserts run in name key order, so two imports can't deadlock.
- An import takes its own label inserts back before it waits for a label that another request created meanwhile. Otherwise a rename of that label to one of the inserted names would wait for the import while the import waits for it. `insertAllUnlessNameUsed` sets a savepoint first, and `undoInsertAll` rolls back to it.
- `insertAllUnlessNameUsed` is one native `INSERT ... SELECT FROM unnest(...) ON CONFLICT DO NOTHING`. Hibernate batching (D10) can't be used here: a unique violation would abort the whole Postgres transaction.
- `insertAll` persists the existing entities and flushes and clears the persistence context every 1,000 cards, so memory stays flat. With new IDs and `persist` there is no select per row. `hibernate.jdbc.batch_size` is 100.
- The lock timeout is set before the first wait (`limitLockWaits()`) and stays for the rest of the transaction.

### Export

`BoardExportService.export` opens a read-only `REPEATABLE_READ` transaction and calls `BoardService.get` inside it. The mapper collects the distinct labels of all cards and sorts them with `sortedByName`. The controller returns the DTO with a `Content-Disposition` header, and the app's `JsonMapper` writes it, so timestamps have the API format. The 200 response is documented by hand as `type: string, format: binary`, and the `BoardFile...Dto` classes must not appear in the document.

### Time limits

`@Transactional(timeoutString = "\${cardigan.board.import-timeout-seconds:30}")` and the same with `export-timeout-seconds`. Hibernate passes the remaining time to every statement as the JDBC query timeout. The Postgres driver enforces it on the client: it sends a cancel request over a second connection and ignores a failure to do so. The limit therefore depends on the Supabase pooler forwarding cancel requests, which the tests against Testcontainers don't cover. Checked on dev on 2026-12-19: with a limit of 1 second and `cards` locked for 10 seconds, the export failed after 1.31 seconds, while the lock was still held. So `SET LOCAL statement_timeout`, which the server would enforce itself, isn't needed. The values are whole seconds and not part of `BoardProperties`, because an annotation can only read a placeholder. Both are also set in `application.yaml`.

*Alternative*: a `TransactionTemplate` built from `BoardProperties`. It would need a transaction manager in every service unit test.

### Configuration (`application.yaml`)

| Key | Value | Why |
|---|---|---|
| `spring.servlet.multipart.enabled` | `true` | Registers Tomcat's multipart limits |
| `spring.servlet.multipart.max-file-size` | `5242880B` | Limit of the `file` part |
| `spring.servlet.multipart.max-request-size` | `5308416B` | Limit of the request up to the closing boundary. `RequestSizeLimitFilter` covers the rest |
| `spring.servlet.multipart.file-size-threshold` | `5308416B` | Parts stay in memory (D12) |
| `server.tomcat.max-http-form-post-size` | `5308416B` | Tomcat counts a part without a file name as form data, with a limit of 2 MB by default |
| `server.tomcat.max-part-header-size` | `8KB` | The default of 512 bytes rejects long file names |
| `server.tomcat.max-swallow-size` | `10MB` | D9 |
| `cardigan.web.multipart-paths` | `/api/v1/boards/import` | |
| `cardigan.web.max-request-body-size-per-path` | `"[/api/v1/boards/import]": 5308416B` | |
| `spring.jpa.properties.hibernate.jdbc.batch_size` | `100` | D10 |
| `spring.datasource.hikari.data-source-properties.logServerErrorDetail` | `false` | With batching, the driver otherwise puts all bound values of a failed row into the exception message, which Hibernate logs. The constraint name stays in the message, so the mapping of unique violations keeps working |
| `cardigan.board.import-timeout-seconds`, `export-timeout-seconds` | `30` | D7 |

### OpenAPI

`@ApiErrors` on `exportBoard`: 404 `NOT_FOUND`. On `importBoard`: 400 `VALIDATION_FAILED`, 409 `CONFLICT`, 422 `INVALID_EXPORT_FILE`. 401, 500 and the transport errors come from the customizer.

### Scaffold without breaking existing tests

- New repository methods have `TODO()` default bodies in the scaffold, so the existing fakes still compile. The implementation removes the defaults.
- `WebProperties.multipartPaths` has a default.
- The `application.yaml` changes for multipart and the resolver bean are not part of the scaffold, because `RequestSizeLimitE2eTest` pins their absence. They come with the group that replaces that test.
- The scaffold contains the controller, so the snapshot is regenerated in that commit and again when the customizer changes.

### Test infrastructure

The fakes for boards, labels, columns and cards implement the new methods (`limitLockWaits()` does nothing in `FakeBoardRepository`). `FakeLabelRepository` skips used name keys like the database. The failing card adapter in `BoardIntegrationTest` can make `insertAll` fail after it stored a part of the cards. `E2eTest` gets a helper that builds multipart bodies byte by byte, for exact sizes and broken bodies. `DatabaseCleaner` needs no change.

## Risks / Trade-offs

- [No limit on simultaneous imports, and each holds its file and parsed content in memory] → Accepted in D12. Size and item limits bound one import, not all of them together.
- [A board with many labeled cards or a file over 5 MB can be exported but not imported] → Accepted in D6 and by the shared spec.
- [A very large board can exceed 30 seconds and then can't be exported, although the shared spec says an export always returns the complete board] → Accepted in D7 and pending for the shared spec. The value is config.
- [A label change that waits for an import fails after 5 seconds] → Accepted in D5. Files are checked before the transaction starts, so the locks are held only while rows are written.
- [The time limit is only checked when a statement runs] → Work between statements is small, because parsing happens before the transaction.
- [More than 50 parts in one request are answered with 413 by Tomcat, although other parts should be ignored] → The default limit stays, and the spec records it as a known deviation. Real clients send two parts.
- [A part other than `file` over 5,242,880 bytes is answered with 413, because Tomcat's `max-file-size` applies to every part, although other parts should be ignored] → Accepted in D15. Only a client that sends a useless part of about 5 MB sees it.
- [The 10 MB swallow limit applies to every path, also without a token] → Accepted in D9.
- [The batch size changes how every write in the app is sent] → The order of statements within a flush stays the same. `logServerErrorDetail` is off, so a failed batch doesn't log row values. C34 and C46 set the batch size themselves, and the E2E tests run with the real `application.yaml`. It isn't put into `application-test.yaml`, because that file overrides `application.yaml` in `:app` and C05 could no longer notice a missing setting.
- [A full import holds its label locks longer than the 5-second lock timeout] → Measured once on dev on 2026-12-19 with 20,000 cards, 200 columns, 500 labels and 10,000 links: the import took 9.61 seconds and the export 2.63 seconds, both within the 30-second limit. A label change that waits for such an import can fail, as accepted in D5.

## Migration Plan

No schema change and no data to convert. Both endpoints are new, so reverting the pull requests removes the feature. Boards that were already imported stay and are normal boards.
