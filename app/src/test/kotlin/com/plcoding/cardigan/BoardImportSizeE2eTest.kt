package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.common.BOARD_FILE
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension

@ExtendWith(OutputCaptureExtension::class)
class BoardImportSizeE2eTest : BoardFileApiE2eTest() {
    enum class Sending(
        val chunked: Boolean,
        val fileName: String?,
    ) {
        CONTENT_LENGTH(chunked = false, fileName = "board.json"),
        CHUNKED(chunked = true, fileName = "board.json"),
        WITHOUT_FILE_NAME(chunked = false, fileName = null),
    }

    private fun send(
        sending: Sending,
        fileSize: Int,
    ): HttpResult = importParts(BodyPart("file", fileOfSize(fileSize), sending.fileName), chunked = sending.chunked)

    private fun notes(size: Int) = BodyPart("note", ByteArray(size) { 'x'.code.toByte() })

    private fun HttpResult.assertTooLarge() {
        assertThat(assertProblem(ErrorCode.PAYLOAD_TOO_LARGE).fieldErrors).isEmpty()
    }

    private fun CapturedOutput.assertNoErrorLine() {
        assertThat(all.lines().filter { " ERROR " in it }).isEmpty()
    }

    // tests.md: be-import-export A33
    @ParameterizedTest
    @EnumSource
    fun `a file of exactly 5 MB is accepted`(sending: Sending) {
        assertThat(send(sending, MAX_FILE_SIZE).status).isEqualTo(201)
    }

    // tests.md: be-import-export A34
    @ParameterizedTest
    @EnumSource
    fun `a file one byte over 5 MB is 413`(sending: Sending) {
        storingNothing { send(sending, MAX_FILE_SIZE + 1) }.assertTooLarge()
    }

    private fun importRequestOfSize(size: Int): ByteArray {
        val file = filePart(BOARD_FILE.toByteArray())
        val first = notes(2_600_000)
        val missing = size - multipartBody(listOf(file, first, notes(0))).size
        return multipartBody(listOf(file, first, notes(missing))).also { check(it.size == size) }
    }

    // tests.md: be-import-export A35
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `a request at the size limit of the whole request is accepted`(chunked: Boolean) {
        assertThat(sendMultipart(importRequestOfSize(MAX_REQUEST_SIZE), chunked = chunked).status).isEqualTo(201)
    }

    // tests.md: be-import-export A35
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `a request one byte over the limit of the whole request is 413`(chunked: Boolean) {
        // why: without a Content-Length, the line break after the closing boundary doesn't count.
        val uncounted = if (chunked) "\r\n".length else 0
        val tooLarge = importRequestOfSize(MAX_REQUEST_SIZE + uncounted + 1)

        storingNothing { sendMultipart(tooLarge, chunked = chunked) }.assertTooLarge()
    }

    // tests.md: be-import-export A36
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `a client that uploads a 6 MB file receives the 413`(chunked: Boolean) {
        importParts(filePart(fileOfSize(6_000_000)), chunked = chunked).assertTooLarge()
    }

    // tests.md: be-import-export A36
    @Test
    fun `a client that sends a 10 MB import request receives the 413`() {
        val size = 10_485_760
        val overhead = multipartBody(listOf(filePart(ByteArray(0)))).size
        val body = multipartBody(listOf(filePart(fileOfSize(size - overhead))))
        check(body.size == size)

        sendMultipart(body).assertTooLarge()
    }

    // tests.md: be-import-export A36
    @Test
    fun `a client that sends 6 MB of JSON to another endpoint receives the 413`() {
        raw("POST", BOARDS, token, createBoardJson(6_000_000), headers = JSON).assertTooLarge()
    }

    // tests.md: be-import-export A37
    @Test
    fun `multipart to another endpoint is 415`() {
        storingNothing { importFile(BOARD_FILE, path = BOARDS) }.assertProblem(ErrorCode.UNSUPPORTED_MEDIA_TYPE)
    }

    private fun createBoardJson(size: Int): ByteArray {
        val start = """{"name":"Roadmap","key":"CRD","pad":""""
        val end = "\"}"
        return (start + "x".repeat(size - start.length - end.length) + end).toByteArray()
    }

    // tests.md: be-import-export A38
    @Test
    fun `other endpoints keep the 256 KB limit`() {
        storingNothing { raw("POST", BOARDS, token, createBoardJson(262_145), headers = JSON) }.assertTooLarge()
    }

    // tests.md: be-import-export A39
    @ParameterizedTest
    @ValueSource(
        strings = ["application/json", "multipart/mixed; boundary=$BOUNDARY", "application/x-www-form-urlencoded"],
    )
    fun `import accepts only form data`(contentType: String) {
        val body =
            when (contentType) {
                "application/json" -> BOARD_FILE.toByteArray()
                "application/x-www-form-urlencoded" -> "file=x".toByteArray()
                else -> multipartBody(listOf(filePart(BOARD_FILE.toByteArray())))
            }

        storingNothing { sendMultipart(body, contentType = contentType) }
            .assertProblem(ErrorCode.UNSUPPORTED_MEDIA_TYPE)
    }

    // tests.md: be-import-export A40
    @Test
    fun `multipart without a boundary is malformed`(output: CapturedOutput) {
        val body = multipartBody(listOf(filePart(BOARD_FILE.toByteArray())))

        val result = sendMultipart(body, contentType = "multipart/form-data")

        assertThat(result.assertProblem(ErrorCode.MALFORMED_REQUEST).fieldErrors).isEmpty()
        output.assertNoErrorLine()
    }

    // tests.md: be-import-export A41
    @Test
    fun `a body that ends in the middle of the file is malformed and stores nothing`(output: CapturedOutput) {
        val file = BOARD_FILE.toByteArray()
        val body = multipartBody(listOf(filePart(file)))
        val closing = "\r\n--$BOUNDARY--\r\n".length
        val cut = body.copyOf(body.size - closing - file.size / 2)

        val result = storingNothing { sendMultipart(cut) }

        assertThat(result.assertProblem(ErrorCode.MALFORMED_REQUEST).fieldErrors).isEmpty()
        output.assertNoErrorLine()
    }

    // tests.md: be-import-export A56
    @Test
    fun `another part over 5 MB is 413`() {
        val body = multipartBody(listOf(filePart(BOARD_FILE.toByteArray()), notes(MAX_FILE_SIZE + 1)))
        check(body.size < MAX_REQUEST_SIZE)

        storingNothing { sendMultipart(body) }.assertTooLarge()
    }

    // tests.md: be-import-export A56
    @Test
    fun `fifty other parts are 413`() {
        val others = List(50) { BodyPart("note$it", "abc") }

        storingNothing { importParts(filePart(BOARD_FILE.toByteArray()), *others.toTypedArray()) }.assertTooLarge()
    }

    // tests.md: be-import-export A58
    @Test
    fun `a chunked form to a public endpoint is 415`() {
        val form = ("a=" + "x".repeat(4_999_998)).toByteArray()

        raw(
            "POST",
            "/api/v1/auth/login",
            body = form,
            chunked = true,
            headers = mapOf("Content-Type" to "application/x-www-form-urlencoded"),
        ).assertProblem(ErrorCode.UNSUPPORTED_MEDIA_TYPE)
    }

    private companion object {
        const val BOARDS = "/api/v1/boards"
        const val MAX_FILE_SIZE = 5_242_880
        const val MAX_REQUEST_SIZE = 5_308_416
        val JSON = mapOf("Content-Type" to "application/json")
    }
}
