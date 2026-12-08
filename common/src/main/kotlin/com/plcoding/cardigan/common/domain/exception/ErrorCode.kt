package com.plcoding.cardigan.common.domain.exception

/**
 * The closed catalog of top-level error codes from the shared `api-errors` spec. Every code has a
 * fixed status, title and detail, so no response text depends on the failure or the request.
 */
enum class ErrorCode(
    val status: Int,
    val title: String,
    val detail: String,
) {
    VALIDATION_FAILED(
        StatusCodes.BAD_REQUEST,
        "Validation failed",
        "One or more request fields are invalid. See fieldErrors.",
    ),
    MALFORMED_REQUEST(StatusCodes.BAD_REQUEST, "Malformed request", "The request body could not be read."),
    UNAUTHENTICATED(StatusCodes.UNAUTHORIZED, "Unauthenticated", "A valid access token is required."),
    INVALID_CREDENTIALS(StatusCodes.UNAUTHORIZED, "Invalid credentials", "The email or password is wrong."),
    INVALID_REFRESH_TOKEN(
        StatusCodes.UNAUTHORIZED,
        "Invalid refresh token",
        "The refresh token is invalid or expired.",
    ),
    NOT_FOUND(StatusCodes.NOT_FOUND, "Not found", "The requested resource does not exist."),
    ROUTE_NOT_FOUND(StatusCodes.NOT_FOUND, "Route not found", "No endpoint matches the request method and path."),
    CONFLICT(StatusCodes.CONFLICT, "Conflict", "The request conflicts with existing data. See fieldErrors."),
    PAYLOAD_TOO_LARGE(StatusCodes.CONTENT_TOO_LARGE, "Payload too large", "The request body exceeds the size limit."),
    UNSUPPORTED_MEDIA_TYPE(
        StatusCodes.UNSUPPORTED_MEDIA_TYPE,
        "Unsupported media type",
        "The request content type is not supported.",
    ),
    INVALID_EXPORT_FILE(
        StatusCodes.UNPROCESSABLE_CONTENT,
        "Invalid export file",
        "The uploaded file is not a valid export file.",
    ),
    RATE_LIMITED(StatusCodes.TOO_MANY_REQUESTS, "Rate limited", "Too many requests. Try again later."),
    INTERNAL_ERROR(StatusCodes.INTERNAL_SERVER_ERROR, "Internal error", "An unexpected error occurred."),
    ;

    val type: String = "urn:cardigan:problem:" + name.lowercase().replace('_', '-')
}
