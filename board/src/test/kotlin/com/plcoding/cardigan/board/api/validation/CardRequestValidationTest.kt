package com.plcoding.cardigan.board.api.validation

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import com.plcoding.cardigan.board.api.controller.plainRequestValidator
import com.plcoding.cardigan.board.api.dto.MoveCardRequest
import com.plcoding.cardigan.board.api.dto.UpdateCardRequest
import com.plcoding.cardigan.common.api.ProblemFieldError
import com.plcoding.cardigan.common.api.validation.RequestValidationException
import com.plcoding.cardigan.common.domain.exception.FieldErrorCode
import org.junit.jupiter.api.Test
import java.math.BigInteger

class CardRequestValidationTest {
    private fun errorsOf(request: Any): List<ProblemFieldError> =
        try {
            plainRequestValidator.validate(request)
            emptyList()
        } catch (e: RequestValidationException) {
            e.fieldErrors
        }

    private fun titleErrors(title: String) = errorsOf(UpdateCardRequest().apply { this.title = title })

    private fun descriptionErrors(description: String) =
        errorsOf(UpdateCardRequest().apply { this.description = description })

    // tests.md: be-cards C12
    @Test
    fun `updated title has a minimum and no tab`() {
        assertThat(titleErrors("   ")).containsExactly(ProblemFieldError("title", FieldErrorCode.REQUIRED))
        assertThat(titleErrors("a\tb")).containsExactly(ProblemFieldError("title", FieldErrorCode.INVALID_CHARACTER))
        assertThat(titleErrors(" ${"😀".repeat(200)} ")).isEmpty()
        assertThat(titleErrors("a".repeat(201)))
            .containsExactly(ProblemFieldError("title", FieldErrorCode.TOO_LONG, max = 200))
    }

    // tests.md: be-cards C12
    @Test
    fun `updated description rejects control characters and lone surrogates and is counted after trimming`() {
        val invalidCharacter = ProblemFieldError("description", FieldErrorCode.INVALID_CHARACTER)

        assertThat(descriptionErrors("a\u0000b")).containsExactly(invalidCharacter)
        assertThat(descriptionErrors("a\uD800b")).containsExactly(invalidCharacter)
        assertThat(descriptionErrors(" ${"a".repeat(10_000)} ")).isEmpty()
    }

    // tests.md: be-cards C13
    @Test
    fun `move request reports both broken fields and leaves the range to the service`() {
        assertThat(errorsOf(MoveCardRequest("abc", null))).containsExactly(
            ProblemFieldError("columnId", FieldErrorCode.INVALID_FORMAT),
            ProblemFieldError("position", FieldErrorCode.REQUIRED),
        )
        assertThat(errorsOf(MoveCardRequest(VALID_ID, BigInteger.valueOf(-1)))).isEmpty()
    }

    // tests.md: be-cards C14
    @Test
    fun `every broken entry of labelIds is reported by its index`() {
        val request = UpdateCardRequest().apply { labelIds = listOf("nope", null, VALID_ID, "1-1-1-1-1") }

        assertThat(errorsOf(request)).containsExactly(
            ProblemFieldError("labelIds[0]", FieldErrorCode.INVALID_FORMAT),
            ProblemFieldError("labelIds[1]", FieldErrorCode.REQUIRED),
            ProblemFieldError("labelIds[3]", FieldErrorCode.INVALID_FORMAT),
        )
    }

    private companion object {
        const val VALID_ID = "0b6a1f43-58c2-4d0e-9a35-3f1c9e2b7d10"
    }
}
