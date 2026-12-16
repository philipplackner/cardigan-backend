package com.plcoding.cardigan.common.api.validation

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import com.plcoding.cardigan.common.api.ProblemFieldError
import com.plcoding.cardigan.common.domain.exception.FieldErrorCode
import jakarta.validation.Validation
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RequiredListEntryTest {
    private val factory = Validation.buildDefaultValidatorFactory()
    private val validator = factory.validator

    @AfterAll
    fun close() = factory.close()

    data class TagRequest(
        val tags: List<
            @Required @ValidUuid
            String?,
        >?,
    )

    private fun errorsOf(tags: List<String?>?) = fieldErrorsOf(validator.validate(TagRequest(tags)))

    // tests.md: be-cards C15
    @Test
    fun `required list entries report a null entry by index and leave the list optional`() {
        assertThat(errorsOf(null)).isEmpty()
        assertThat(errorsOf(emptyList())).isEmpty()
        assertThat(errorsOf(listOf("0b6a1f43-58c2-4d0e-9a35-3f1c9e2b7d10", null)))
            .containsExactly(ProblemFieldError("tags[1]", FieldErrorCode.REQUIRED))
    }
}
