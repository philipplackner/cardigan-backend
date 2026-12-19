package com.plcoding.cardigan.common.api.web

import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.mock.web.MockHttpServletRequest

class PathMultipartResolverTest {
    private val resolver = PathMultipartResolver(setOf(IMPORT_PATH))

    private fun request(
        method: String = "POST",
        path: String = IMPORT_PATH,
        contentType: String? = FORM_DATA,
    ) = MockHttpServletRequest(method, path).apply { this.contentType = contentType }

    // tests.md: be-import-export C03
    @ParameterizedTest
    @ValueSource(strings = [FORM_DATA, "Multipart/Form-Data"])
    fun `form data POST to the configured path is multipart`(contentType: String) {
        assertThat(resolver.isMultipart(request(contentType = contentType))).isTrue()
    }

    // tests.md: be-import-export C03
    @Test
    fun `the configured path is found behind a context path`() {
        val request = request(path = "/ctx$IMPORT_PATH").apply { contextPath = "/ctx" }

        assertThat(resolver.isMultipart(request)).isTrue()
    }

    // tests.md: be-import-export C03
    @ParameterizedTest
    @CsvSource(
        "PUT, /api/v1/boards/import",
        "POST, /api/v1/boards",
        "POST, /api/v1/boards/import/",
        "POST, /api/v1/boards/import/x",
    )
    fun `form data with another method or to another path is not multipart`(
        method: String,
        path: String,
    ) {
        assertThat(resolver.isMultipart(request(method = method, path = path))).isFalse()
    }

    // tests.md: be-import-export C03
    @Test
    fun `other content types and a missing one are not multipart`() {
        listOf("application/json", "multipart/mixed; boundary=x", null).forEach { contentType ->
            assertThat(resolver.isMultipart(request(contentType = contentType)), "$contentType").isFalse()
        }
    }

    // tests.md: be-import-export C03
    @Test
    fun `without configured paths no request is multipart`() {
        assertThat(PathMultipartResolver(emptySet()).isMultipart(request())).isFalse()
    }

    private companion object {
        const val IMPORT_PATH = "/api/v1/boards/import"
        const val FORM_DATA = "multipart/form-data; boundary=x"
    }
}
