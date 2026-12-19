package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.common.BOARD_FILE
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension

@ExtendWith(OutputCaptureExtension::class)
class BoardImportEncodedPathAdversaryE2eTest : BoardFileApiE2eTest() {
    private fun upload(
        fileSize: Int,
        chunked: Boolean,
    ): HttpResult = importParts(filePart(fileOfSize(fileSize)), chunked = chunked, path = ENCODED_IMPORT)

    // adversary: be-import-export board-import-export > Import request size > File at the limit
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `the encoded import path accepts a file of exactly 5 MB`(chunked: Boolean) {
        assertThat(upload(MAX_FILE_SIZE, chunked).imported()["key"]).isEqualTo("CRD")
    }

    // adversary: be-import-export board-import-export > Import request size > One byte over
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `the encoded import path rejects a file one byte over 5 MB`(chunked: Boolean) {
        val result = storingNothing { upload(MAX_FILE_SIZE + 1, chunked) }

        assertThat(result.assertProblem(ErrorCode.PAYLOAD_TOO_LARGE).fieldErrors).isEmpty()
    }

    // adversary: be-import-export board-import-export > Broken multipart bodies
    @Test
    fun `a broken body to the encoded import path is malformed and not an error in the log`(output: CapturedOutput) {
        val cut = multipartBody(listOf(filePart(BOARD_FILE.toByteArray()))).copyOf(500)

        val result = storingNothing { sendMultipart(cut, path = ENCODED_IMPORT) }

        assertThat(result.assertProblem(ErrorCode.MALFORMED_REQUEST).fieldErrors).isEmpty()
        val logged = output.all.lines()
        assertThat(logged.filter { " ERROR " in it }).isEmpty()
    }

    // adversary: be-import-export board-import-export > Multipart is parsed only for the import
    @Test
    fun `an encoded path of another endpoint keeps the 256 KB limit and takes no multipart`() {
        val json = ByteArray(262_145) { ' '.code.toByte() }
        val headers = mapOf("Content-Type" to "application/json")

        raw("POST", ENCODED_BOARDS, token, json, chunked = true, headers = headers)
            .assertProblem(ErrorCode.PAYLOAD_TOO_LARGE)
        importFile(BOARD_FILE, path = ENCODED_BOARDS).assertProblem(ErrorCode.UNSUPPORTED_MEDIA_TYPE)
    }

    private companion object {
        const val ENCODED_IMPORT = "/api/v1/boards/%69mport"
        const val ENCODED_BOARDS = "/api/v1/board%73"
        const val MAX_FILE_SIZE = 5_242_880
    }
}
