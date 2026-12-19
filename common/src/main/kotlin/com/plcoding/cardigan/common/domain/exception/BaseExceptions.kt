package com.plcoding.cardigan.common.domain.exception

/** A referenced resource doesn't exist or belongs to another user. Answered with 404 `NOT_FOUND`. */
open class ResourceNotFoundException(
    message: String? = null,
) : RuntimeException(message)

/**
 * A request would break a uniqueness rule on [field]. Answered with 409 `CONFLICT` and the field
 * error `ALREADY_USED` on [field], given as the JSON path in the request body.
 */
open class UniquenessConflictException(
    val field: String,
    message: String? = null,
) : RuntimeException(message)

/** The request has no valid identity. Answered with 401 `UNAUTHENTICATED`. */
open class UnauthenticatedException(
    message: String? = null,
) : RuntimeException(message)

/**
 * The integer in [field] lies outside a range that depends on stored data, so a request DTO
 * constraint can't check it. Answered with 400 `VALIDATION_FAILED` and the field error
 * `OUT_OF_RANGE` with [min] and [max] on [field], given as the JSON path in the request body.
 */
open class FieldOutOfRangeException(
    val field: String,
    val min: Long,
    val max: Long,
    message: String? = null,
) : RuntimeException(message)

/** The email or password of a login is wrong. Answered with 401 `INVALID_CREDENTIALS`, with no bearer challenge. */
open class InvalidCredentialsException(
    message: String? = null,
) : RuntimeException(message)

/** A refresh token is missing, unknown, expired or revoked. Answered with 401 `INVALID_REFRESH_TOKEN`, with no bearer challenge. */
open class InvalidRefreshTokenException(
    message: String? = null,
) : RuntimeException(message)

/**
 * A rate limit is used up. Answered with 429 `RATE_LIMITED` and a `Retry-After` header of
 * [retryAfterSeconds], which is at least 1.
 */
open class RateLimitedException(
    val retryAfterSeconds: Long,
    message: String? = null,
) : RuntimeException(message) {
    init {
        require(retryAfterSeconds >= 1) { "retryAfterSeconds must be at least 1" }
    }
}

/**
 * An uploaded export file breaks [rule] at [path], a JSON path in the file or `$` for the whole file.
 * Answered with 422 `INVALID_EXPORT_FILE` and no field errors. Both values are logged, so they never
 * hold content of the file.
 */
open class InvalidExportFileException(
    val path: String,
    val rule: String,
) : RuntimeException("Invalid export file: $rule at $path")
