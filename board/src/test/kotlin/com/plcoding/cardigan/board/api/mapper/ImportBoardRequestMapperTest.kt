package com.plcoding.cardigan.board.api.mapper

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isSameInstanceAs
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockPart

class ImportBoardRequestMapperTest {
    private val request = MockHttpServletRequest("POST", "/api/v1/boards/import")

    // tests.md: be-import-export C26
    @Test
    fun `without parts file and key are null, also with a key in the query string`() {
        request.queryString = "key=ZZZ"
        request.addParameter("key", "ZZZ")

        val mapped = request.toImportBoardRequest()

        assertThat(mapped.file).isNull()
        assertThat(mapped.key).isNull()
    }

    // tests.md: be-import-export C26
    @Test
    fun `the first file part and the first key part count`() {
        val firstFile = MockPart("file", "first.json", "first".toByteArray())
        request.addPart(firstFile)
        request.addPart(MockPart("file", "second.json", "second".toByteArray()))
        request.addPart(MockPart("key", "AAA".toByteArray()))
        request.addPart(MockPart("key", "BBB".toByteArray()))

        val mapped = request.toImportBoardRequest()

        assertThat(mapped.file).isSameInstanceAs(firstFile)
        assertThat(mapped.key).isEqualTo("AAA")
    }

    // tests.md: be-import-export C26
    @Test
    fun `the key part is read as UTF-8, whatever charset it names`() {
        listOf(MediaType("text", "plain", Charsets.ISO_8859_1), null).forEach { contentType ->
            val request = MockHttpServletRequest("POST", "/api/v1/boards/import")
            val key = MockPart("key", "ÄBCDE".toByteArray(Charsets.UTF_8))
            contentType?.let { key.headers.contentType = it }
            request.addPart(key)

            assertThat(request.toImportBoardRequest().key, "$contentType").isEqualTo("ÄBCDE")
        }
    }
}
