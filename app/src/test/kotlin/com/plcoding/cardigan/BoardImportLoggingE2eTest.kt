package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import com.plcoding.cardigan.common.fileWith
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.http.HttpMethod
import java.util.UUID

@ExtendWith(OutputCaptureExtension::class)
class BoardImportLoggingE2eTest : BoardFileApiE2eTest() {
    private fun CapturedOutput.linesAddedBy(request: () -> Unit): List<String> {
        val before = all.length
        request()
        return all.substring(before).lines()
    }

    // tests.md: be-import-export A42
    @Test
    fun `a rejected file is logged once with path and rule but without its content`(output: CapturedOutput) {
        val path = "board.columns[1].cards[0].title"
        val title = "zq9x-marker".repeat(19).take(201)

        val result = importFile(fileWith(path to "\"$title\""))

        result.assertInvalidFile()
        val entries =
            output.all
                .lines()
                .filter { path in it }
        assertThat(entries).hasSize(1)
        assertThat(entries.single()).contains(" INFO ")
        assertThat(entries.single()).contains("TOO_LONG")
        assertThat(output.all).doesNotContain(MARKER)
        assertThat(result.body).doesNotContain(path)
        assertThat(result.body).doesNotContain("TOO_LONG")
    }

    // tests.md: be-import-export A43
    @Test
    fun `a value of the wrong type is logged by its path only`(output: CapturedOutput) {
        val card = cardJson(8).replace("\"number\":8", "\"number\":\"$MARKER\"")

        val lines =
            output.linesAddedBy {
                importFile(
                    fileWith("board.columns[0].cards[2]" to card),
                ).assertInvalidFile()
            }

        assertThat(lines.filter { " INFO " in it && "board.columns[0].cards[2].number" in it }).hasSize(1)
        assertThat(output.all).doesNotContain(MARKER)
    }

    // tests.md: be-import-export A43
    @Test
    fun `content that isn't JSON is not quoted in the log`(output: CapturedOutput) {
        val lines = output.linesAddedBy { importFile(MARKER).assertInvalidFile() }

        assertThat(lines.filter { " INFO " in it }).hasSize(1)
        assertThat(output.all).doesNotContain(MARKER)
    }

    // tests.md: be-import-export A59
    @Test
    fun `a failed write logs no values of the row`(output: CapturedOutput) {
        val email = "$MARKER@example.com"
        val transaction =
            openTransaction(
                """
                INSERT INTO user_service.users (id, email, password_hash, created_at, updated_at)
                VALUES (?::uuid, ?, 'hash', now(), now())
                """,
                UUID.randomUUID().toString(),
                email,
            )

        val result =
            transaction.use {
                val register =
                    start {
                        call(
                            HttpMethod.POST,
                            "/api/v1/auth/register",
                            json =
                                json(
                                    "email" to email,
                                    "password" to SIGN_IN_PASSWORD,
                                    "refreshTokenTransport" to "BODY",
                                ),
                        )
                    }
                awaitWaiting(register)
                it.commit()
                register.result()
            }

        assertThat(result.assertProblem(ErrorCode.CONFLICT).fieldErrors)
            .isEqualTo(listOf(fieldError("email", "ALREADY_USED")))
        listOf(MARKER, "\$2a\$", "\$2b\$", "\$2y\$").forEach { assertThat(output.all).doesNotContain(it) }
    }

    private companion object {
        const val MARKER = "zq9x"
    }
}
