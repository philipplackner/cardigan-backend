package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.common.BOARD_FILE
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class BoardImportBodyAdversaryE2eTest : BoardFileApiE2eTest() {
    private fun validImportPaddedAfterClosingBoundaryTo(size: Int): ByteArray =
        multipartBody(listOf(filePart(BOARD_FILE.toByteArray()))).copyOf(size)

    // adversary: be-import-export shared board-export-format > Import size limits
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `bytes after the closing boundary count for the limit of the whole request`(chunked: Boolean) {
        val tooLarge = validImportPaddedAfterClosingBoundaryTo(MAX_REQUEST_SIZE + 1)

        val result = storingNothing { sendMultipart(tooLarge, chunked = chunked) }

        assertThat(result.assertProblem(ErrorCode.PAYLOAD_TOO_LARGE).fieldErrors).isEmpty()
        assertThat(sendMultipart(validImportPaddedAfterClosingBoundaryTo(MAX_REQUEST_SIZE), chunked = chunked).status)
            .isEqualTo(201)
    }

    // adversary: be-import-export shared board-export-format > Import upload > Missing file
    @Test
    fun `a multipart body without any part misses its file`() {
        sendMultipart("--$BOUNDARY--\r\n".toByteArray()).assertFieldErrors(fieldError("file", "REQUIRED"))
    }

    private companion object {
        const val MAX_REQUEST_SIZE = 5_308_416
    }
}
