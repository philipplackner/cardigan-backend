package com.plcoding.cardigan.board.api.validation

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import com.plcoding.cardigan.board.api.controller.plainRequestValidator
import com.plcoding.cardigan.board.api.dto.ImportBoardRequest
import com.plcoding.cardigan.common.api.ProblemFieldError
import com.plcoding.cardigan.common.api.validation.RequestValidationException
import com.plcoding.cardigan.common.domain.exception.FieldErrorCode
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockPart

class ImportBoardRequestValidationTest {
    private val file = MockPart("file", "board.json", "{}".toByteArray())

    private fun errorsOf(request: ImportBoardRequest): List<ProblemFieldError> =
        try {
            plainRequestValidator.validate(request)
            emptyList()
        } catch (e: RequestValidationException) {
            e.fieldErrors
        }

    // tests.md: be-import-export C27
    @Test
    fun `a file without a key or with a valid one passes`() {
        listOf(null, " crd ").forEach { key ->
            assertThat(errorsOf(ImportBoardRequest(file, key)), "key $key").isEmpty()
        }
    }

    // tests.md: be-import-export C27
    @Test
    fun `a present key follows the rules of a board key`() {
        mapOf(
            "" to ProblemFieldError("key", FieldErrorCode.REQUIRED),
            "\u3000" to ProblemFieldError("key", FieldErrorCode.REQUIRED),
            "C" to ProblemFieldError("key", FieldErrorCode.TOO_SHORT, min = 2),
            "ABCDEF" to ProblemFieldError("key", FieldErrorCode.TOO_LONG, max = 5),
            "C1" to ProblemFieldError("key", FieldErrorCode.INVALID_FORMAT),
            "C\tD" to ProblemFieldError("key", FieldErrorCode.INVALID_FORMAT),
        ).forEach { (key, error) ->
            assertThat(errorsOf(ImportBoardRequest(file, key)), "key '$key'").containsExactly(error)
        }
    }

    // tests.md: be-import-export C27
    @Test
    fun `a missing file is REQUIRED`() {
        assertThat(errorsOf(ImportBoardRequest(file = null, key = null)))
            .containsExactly(ProblemFieldError("file", FieldErrorCode.REQUIRED))
    }
}
