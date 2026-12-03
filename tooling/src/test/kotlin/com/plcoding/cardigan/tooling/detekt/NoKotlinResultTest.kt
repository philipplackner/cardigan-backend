package com.plcoding.cardigan.tooling.detekt

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.single
import dev.detekt.api.Finding
import dev.detekt.test.TestConfig
import dev.detekt.test.lintWithContext
import dev.detekt.test.location
import dev.detekt.test.utils.createEnvironment
import org.junit.jupiter.api.Test

class NoKotlinResultTest {
    private val rule = NoKotlinResult(TestConfig("active" to true))
    private val environment = createEnvironment()

    private fun lint(code: String): List<Finding> = rule.lintWithContext(environment, code.trimIndent())

    private fun List<Finding>.lines() = map { it.location.source.line }

    @Test
    fun `Result as a return type is reported`() {
        val findings =
            lint(
                """
                class Board

                fun find(): Result<Board> = TODO()
                """,
            )

        assertThat(findings.lines()).containsExactly(3)
    }

    @Test
    fun `Result failure and Result success calls are reported`() {
        val findings =
            lint(
                """
                fun fail(e: Exception) {
                    Result.failure<Int>(e)
                    Result.success(1)
                }
                """,
            )

        assertThat(findings.lines()).containsExactly(2, 3)
    }

    @Test
    fun `an own class named Result is not reported`() {
        val findings =
            lint(
                """
                package com.example

                class Result(val value: Int) {
                    companion object {
                        fun success(value: Int) = Result(value)

                        fun failure(value: Int) = Result(value)
                    }
                }

                fun find(): Result = Result.success(1)

                fun fail(): Result? = Result.failure(2)
                """,
            )

        assertThat(findings).isEmpty()
    }

    @Test
    fun `Result as a type argument is reported once, at the inner type`() {
        val findings =
            lint(
                """
                val outcomes: List<Result<Int>> = emptyList()
                """,
            )

        assertThat(findings)
            .single()
            .transform { it.location.source.column }
            .isEqualTo("val outcomes: List<".length + 1)
    }

    @Test
    fun `nullable and fully qualified Result types are reported`() {
        val findings =
            lint(
                """
                fun first(value: Result<Int>?) = value

                fun second(value: kotlin.Result<String>) = value
                """,
            )

        assertThat(findings.lines()).containsExactly(1, 3)
    }

    @Test
    fun `runCatching with an inferred type is left to ForbiddenMethodCall`() {
        val findings =
            lint(
                """
                fun parse(value: String) = runCatching { value.toInt() }
                """,
            )

        assertThat(findings).isEmpty()
    }

    @Test
    fun `functions named success or failure on other types are not reported`() {
        val findings =
            lint(
                """
                object Outcomes {
                    fun success(value: Int) = value

                    fun failure(value: Int) = value
                }

                fun use() = Outcomes.success(1) + Outcomes.failure(2)
                """,
            )

        assertThat(findings).isEmpty()
    }

    @Test
    fun `the message names what was found and the replacement`() {
        val findings = lint("fun find(): Result<Int> = TODO()")

        assertThat(findings)
            .single()
            .transform { it.message }
            .isEqualTo("Type 'kotlin.Result' is not allowed. Throw a :common base exception instead.")
    }

    @Test
    fun `the call message names the factory`() {
        val findings = lint("fun fail(e: Exception) { Result.failure<Int>(e) }")

        assertThat(findings)
            .single()
            .transform { it.message }
            .isEqualTo(
                "Call of 'kotlin.Result.Companion.failure' is not allowed. Throw a :common base exception instead.",
            )
    }

    @Test
    fun `the rule's name is NoKotlinResult`() {
        assertThat(NoKotlinResult(TestConfig()).ruleName.value).isEqualTo("NoKotlinResult")
    }
}
