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
