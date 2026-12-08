package com.plcoding.cardigan.common.domain.exception

/** The HTTP status codes of the [ErrorCode] catalog, usable in annotations. */
object StatusCodes {
    const val BAD_REQUEST = 400
    const val UNAUTHORIZED = 401
    const val NOT_FOUND = 404
    const val CONFLICT = 409
    const val CONTENT_TOO_LARGE = 413
    const val UNSUPPORTED_MEDIA_TYPE = 415
    const val UNPROCESSABLE_CONTENT = 422
    const val TOO_MANY_REQUESTS = 429
    const val INTERNAL_SERVER_ERROR = 500
}
