package com.plcoding.cardigan.common.api

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import com.plcoding.cardigan.common.fake.LogCapture
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.MultipartException
import tools.jackson.databind.json.JsonMapper

class MultipartErrorHandlingTest {
    @RestController
    private class ThrowingController {
        @GetMapping("/broken")
        fun broken(): Unit = throw MultipartException("broken")

        @GetMapping("/too-large")
        fun tooLarge(): Unit = throw MaxUploadSizeExceededException(5_242_880)
    }

    private val mockMvc =
        MockMvcBuilders
            .standaloneSetup(ThrowingController())
            .setControllerAdvice(CommonExceptionHandler())
            .build()

    // tests.md: be-import-export C02
    @ParameterizedTest
    @CsvSource(
        "/broken, 400, MALFORMED_REQUEST",
        "/too-large, 413, PAYLOAD_TOO_LARGE",
    )
    fun `multipart errors are 400, size errors among them 413, and neither is logged as an error`(
        path: String,
        status: Int,
        code: String,
    ) {
        LogCapture(CommonExceptionHandler::class.java).use { logs ->
            val response =
                mockMvc
                    .perform(get(path))
                    .andReturn()
                    .response

            assertThat(response.status).isEqualTo(status)
            assertThat(MediaType.parseMediaType(response.contentType!!))
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON)
            val body = JsonMapper.shared().readTree(response.contentAsString)
            assertThat(body["code"].asString()).isEqualTo(code)
            assertThat(body["fieldErrors"].isArray).isTrue()
            assertThat(body["fieldErrors"].toList()).isEmpty()
            assertThat(logs.errors).isEmpty()
        }
    }
}
