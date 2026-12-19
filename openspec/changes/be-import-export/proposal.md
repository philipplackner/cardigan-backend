# Proposal

## Why

Users can't get a board out of Cardigan or bring one back in, so there is no way to back up a board, copy it or move it to another account. Boards, columns, cards and labels are complete, and `mob-import-export-connect` and `web-import-export-connect` wait for these endpoints (breakdown chunk `be-import-export`, GitHub issue #3). See `decisions.md` for every settled choice.

## What Changes

- Two protected endpoints with the tag `Boards` (D1):
  - `GET /api/v1/boards/{boardId}/export` (`exportBoard`) returns the board as a JSON file download.
  - `POST /api/v1/boards/import` (`importBoard`) takes a `multipart/form-data` request with a `file` part and an optional `key` part, creates the board and returns 201 with the full board.
- The export response is documented as a binary file, not as a typed schema (D2).
- The request parts are checked before the file content (D3), and an empty `key` part is an invalid key (D4).
- An import reuses or creates labels correctly while other requests change them, and keeps the labels it uses locked until it ends (D5).
- A file may hold at most 10,000 card-label links, on top of the shared item limits (D6).
- The database work of an import and of an export is cut off after 30 seconds (D7).
- Multipart parsing is turned on, but only for the import path. Every other endpoint keeps the 256 KB limit (D12).
- The server reads up to 10 MB of a rejected body, on every path, so that clients receive the 413 (D9).
- `:common` gets a base exception for 422 `INVALID_EXPORT_FILE`, and a broken multipart body becomes 400 `MALFORMED_REQUEST` instead of 500.
- JDBC batching is turned on for all writes (D10).
- `openapi.json` gets the two operations and the schema of the import request. Nothing is removed or renamed.

Not in this change: async jobs, other tools' formats, exporting several boards at once, client UI, changes to the shared specs.

## Shared requirements implemented or depended on

| Spec | Requirement | How |
|---|---|---|
| `board-export-format` | Export file identifies its format and version | Implemented |
| `board-export-format` | Export file contains the complete board | Implemented |
| `board-export-format` | Exported cards | Implemented |
| `board-export-format` | Export file has no identifiers or positions | Implemented |
| `board-export-format` | Export download | Implemented, plus the time limit of D7 (pending) |
| `board-export-format` | Import upload | Implemented. Known deviation: a part over 5,242,880 bytes (D15) or more than 50 parts is a 413 |
| `board-export-format` | Import size limits | Implemented. The part about what stands in front of the backend belongs to the deployment |
| `board-export-format` | Import item limits | Implemented, plus the link limit of D6 (pending) |
| `board-export-format` | Import is all or nothing | Implemented |
| `board-export-format` | Unreadable or unsupported files | Implemented |
| `board-export-format` | Import validates every rule of the domain | Implemented |
| `board-export-format` | Missing and wrong-typed values in the file | Implemented |
| `board-export-format` | Card numbers in the file | Implemented |
| `board-export-format` | Card labels must be declared in the file | Implemented |
| `board-export-format` | Labels are reused by name on import | Implemented |
| `board-export-format` | Imported board key and clashes | Implemented, with an empty part as `REQUIRED` (D4, pending) |
| `board-export-format` | Imported board structure | Implemented |
| `board-export-format` | Imported data gets new identity and times | Implemented |
| `api-errors` | Top-level error codes | `INVALID_EXPORT_FILE` is used for the first time |
| `api-errors` | Error precedence | Used, with 400 before 422 on import (D3, pending) |
| `api-errors` | Validation errors report all broken fields | Used for `file` and `key` |
| `api-errors` | Uniqueness clashes are conflicts | Used for the board key |
| `api-errors` | Other users' data is not found, never forbidden | Used for export |
| `api-conventions` | Request body size limit | Kept for every other endpoint. The import path has its own limit |
| `api-conventions` | Timestamps are UTC strings with milliseconds | Used in the file |
| `api-conventions` | Label list order | Used for the file's labels |
| `api-conventions` | Success status codes and bodies | Import returns 201 with the full board |
| `api-conventions` | Malformed path identifiers are not found | Used for export |
| `api-conventions` | Changes within a version are additive | Kept: only new operations |
| `api-conventions` | Backend time can be set in tests | Used for `exportedAt`, the file name and the import time |
| `domain-board` | Board name | Used for the file's board |
| `domain-board` | Board key format | Used for the file's key and the `key` part |
| `domain-board` | Board key is unique among a user's existing boards | Used |
| `domain-column` | Column name | Used for the file's columns |
| `domain-card` | Card title | Used for the file's cards |
| `domain-card` | Card description | Used for the file's cards |
| `domain-card` | Card number is unique per board and never reused | The import part is implemented |
| `domain-card` | Card labels are a set sorted by name | Used for export and import |
| `domain-label` | Label name | Used for the file's labels |
| `domain-label` | Label names are unique per user ignoring case | Used to match labels |
| `domain-label` | Label color is a palette name | Used for the file's labels |
| `domain-ordering` | Columns have dense positions in their board | Used: positions come from the array order |
| `domain-ordering` | Cards have dense positions in their column | Used: positions come from the array order |
| `text-length` | Text is normalized before validation | Used for every text in the file |
| `text-length` | Length is counted in Unicode code points | Used for every text in the file |
| `text-length` | Invalid characters are rejected | Used for every text in the file |

Pending means the rule goes beyond the shared spec today. The user adds it to `cardigan-specs` separately (D8).

## Capabilities

### New Capabilities
- `board-import-export`: the two endpoints for downloading a board as a file and recreating a board from one, with the backend-specific rules for checks, limits, concurrency, logging and the API document.

### Modified Capabilities
- `error-responses`: the 413 for a body with `Content-Length` 307200 no longer applies to the import path, which has its own limit.

## Impact

- **`:board`**: new controller, services, file parser and validator, import model, and bulk inserts in the label, column and card repositories.
- **`:common`**: new base exception and its mapping, handling of multipart errors, a multipart resolver limited to configured paths, a size limit filter that keeps Tomcat from parsing forms on every other path, and OpenAPI support for documented multipart bodies.
- **`:app`**: `application.yaml` (multipart limits, the size limit of the import path, Tomcat limits, JDBC batch size, no row values in database error messages, time limits), `RequestSizeLimitE2eTest`, the OpenAPI snapshot.
- **`AGENTS.md`**: the exception for the binary export response, the new base exception, the multipart rule.
- **Database**: no schema change.
- **Dependencies**: none.
- **Clients**: the connect changes can generate code from the new operations.
