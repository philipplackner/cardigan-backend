package com.plcoding.cardigan.common.api.web

import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.multipart.support.StandardServletMultipartResolver

/** Parses `multipart/form-data` only for POST requests to exactly one of the [paths]. */
class PathMultipartResolver(
    private val paths: Set<String>,
) : StandardServletMultipartResolver() {
    override fun isMultipart(request: HttpServletRequest): Boolean = TODO()
}
