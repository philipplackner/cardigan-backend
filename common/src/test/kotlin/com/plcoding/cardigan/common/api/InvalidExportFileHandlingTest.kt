package com.plcoding.cardigan.common.api

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isTrue
import ch.qos.logback.classic.Level
import com.plcoding.cardigan.common.domain.exception.InvalidExportFileException
import com.plcoding.cardigan.common.fake.LogCapture
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.json.JsonMapper

class InvalidExportFileHandlingTest {
    @RestController
    private class ThrowingController {
        @GetMapping("/rejected-file")
        fun reject(): Unit = throw InvalidExportFileException("board.columns[1].name", "TOO_LONG")
    }

    private val mockMvc =
        MockMvcBuilders
            .standaloneSetup(ThrowingController())
            .setControllerAdvice(CommonExceptionHandler())
            .build()

    // tests.md: be-import-export C01
    @Test
    fun `invalid export file is 422 without path and rule, which are logged in one INFO entry`() {
        LogCapture(CommonExceptionHandler::class.java).use { logs ->
            val response =
                mockMvc
                    .perform(get("/rejected-file"))
                    .andReturn()
                    .response

            assertThat(response.status).isEqualTo(422)
            assertThat(MediaType.parseMediaType(response.contentType!!))
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON)
            val body = JsonMapper.shared().readTree(response.contentAsString)
            assertThat(body["status"].asInt()).isEqualTo(422)
            assertThat(body["type"].asString()).isEqualTo("urn:cardigan:problem:invalid-export-file")
            assertThat(body["code"].asString()).isEqualTo("INVALID_EXPORT_FILE")
            assertThat(body["fieldErrors"].isArray).isTrue()
            assertThat(body["fieldErrors"].toList()).isEmpty()
            assertThat(response.contentAsString).doesNotContain("board.columns")
            assertThat(response.contentAsString).doesNotContain("TOO_LONG")

            assertThat(logs.events).hasSize(1)
            val event = logs.events.single()
            assertThat(event.level).isEqualTo(Level.INFO)
            assertThat(event.formattedMessage).contains("board.columns[1].name")
            assertThat(event.formattedMessage).contains("TOO_LONG")
            assertThat(event.throwableProxy).isNull()
        }
    }
}
