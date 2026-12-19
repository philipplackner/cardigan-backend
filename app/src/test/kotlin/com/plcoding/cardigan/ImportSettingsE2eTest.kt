package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isNotNull
import jakarta.servlet.MultipartConfigElement
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationContext
import org.springframework.core.env.Environment

/** Settings of `application.yaml` whose effect no response shows. */
class ImportSettingsE2eTest : E2eTest() {
    @Autowired
    private lateinit var context: ApplicationContext

    @Autowired
    private lateinit var environment: Environment

    // tests.md: be-import-export C05
    @Test
    fun `an upload of the maximum size stays in memory`() {
        val multipart = context.getBeanProvider(MultipartConfigElement::class.java).ifAvailable

        assertThat(multipart, "multipart settings").isNotNull().given {
            assertThat(it.maxRequestSize).isEqualTo(5_308_416L)
            assertThat(it.fileSizeThreshold.toLong()).isGreaterThanOrEqualTo(it.maxRequestSize)
        }
    }

    // tests.md: be-import-export C05
    @Test
    fun `time limits and batch size are configured`() {
        assertThat(environment.getProperty("cardigan.board.import-timeout-seconds")).isEqualTo("30")
        assertThat(environment.getProperty("cardigan.board.export-timeout-seconds")).isEqualTo("30")
        assertThat(environment.getProperty("spring.jpa.properties.hibernate.jdbc.batch_size")).isEqualTo("100")
    }
}
