package com.plcoding.cardigan.common.api.web

import jakarta.servlet.http.HttpServletRequest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.web.multipart.support.StandardServletMultipartResolver

/** Parses `multipart/form-data` only for POST requests to exactly one of the [paths]. */
class PathMultipartResolver(
    private val paths: Set<String>,
) : StandardServletMultipartResolver() {
    override fun isMultipart(request: HttpServletRequest): Boolean =
        request.method == HttpMethod.POST.name() &&
            request.decodedPath in paths &&
            request.contentType
                ?.substringBefore(';')
                ?.trim()
                .equals(MediaType.MULTIPART_FORM_DATA_VALUE, ignoreCase = true)
}

@Configuration(proxyBeanMethods = false)
class MultipartResolverConfig {
    // DispatcherServlet looks the resolver up by this name.
    @Bean
    fun multipartResolver(properties: WebProperties): PathMultipartResolver =
        PathMultipartResolver(properties.multipartPaths)
}
