package com.plcoding.cardigan.tooling.detekt

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.prop
import assertk.assertions.single
import dev.detekt.api.Finding
import dev.detekt.test.TestConfig
import dev.detekt.test.lint
import dev.detekt.test.location
import org.junit.jupiter.api.Test

class LongCommentTest {
    private val rule = LongComment(TestConfig("active" to true))

    private fun lint(
        code: String,
        rule: LongComment = this.rule,
    ): List<Finding> = rule.lint(code.trimIndent(), compile = false)

    private fun List<Finding>.lines() = map { it.location.source.line }

    private fun text(length: Int) = "x".repeat(length)

    @Test
    fun `two consecutive line comments are not reported`() {
        val findings =
            lint(
                """
                fun f() {
                    // one
                    // two
                    val x = 1
                }
                """,
            )

        assertThat(findings).isEmpty()
    }

    @Test
    fun `three consecutive line comments are reported once at the first line`() {
        val findings =
            lint(
                """
                fun f() {
                    // one
                    // two
                    // three
                    val x = 1
                }
                """,
            )

        assertThat(findings.lines()).containsExactly(2)
    }

    @Test
    fun `three comment lines before a declaration count as one comment`() {
        val findings =
            lint(
                """
                // one
                // two
                // three
                fun f() = 1
                """,
            )

        assertThat(findings.lines()).containsExactly(1)
    }

    @Test
    fun `a comment of 149 characters is not reported, one of 150 is`() {
        val findings =
            lint(
                """
                // ${text(149)}
                val a = 1

                // ${text(150)}
                val b = 1
                """,
            )

        assertThat(findings.lines()).containsExactly(4)
    }

    @Test
    fun `the length counts all lines of a comment joined by one space`() {
        val findings =
            lint(
                """
                // ${text(74)}
                // ${text(74)}
                val a = 1

                // ${text(74)}
                // ${text(75)}
                val b = 1
                """,
            )

        assertThat(findings.lines()).containsExactly(5)
    }

    @Test
    fun `a block comment over the limit is reported, a short one is not`() {
        val findings =
            lint(
                """
                /* short */
                val a = 1

                /*
                 * one
                 * two
                 * three
                 */
                val b = 1
                """,
            )

        assertThat(findings.lines()).containsExactly(4)
    }

    @Test
    fun `a KDoc over the limit is not reported`() {
        val findings =
            lint(
                """
                /**
                 * one
                 * two
                 * three ${text(150)}
                 */
                fun f() = 1
                """,
            )

        assertThat(findings).isEmpty()
    }

    @Test
    fun `comments split by a blank line or by code count separately`() {
        val findings =
            lint(
                """
                fun f() {
                    // one
                    // two

                    // three
                    val x = 1
                    // four
                    // five
                    val y = 2
                    // six
                }
                """,
            )

        assertThat(findings).isEmpty()
    }

    @Test
    fun `a trailing comment after code counts alone`() {
        val findings =
            lint(
                """
                fun f() {
                    val x = 1 // one
                    // two
                    // three
                    val y = 2
                }
                """,
            )

        assertThat(findings).isEmpty()
    }

    @Test
    fun `a long trailing comment is reported`() {
        val findings = lint("val x = 1 // ${text(150)}\n")

        assertThat(findings.lines()).containsExactly(1)
    }

    @Test
    fun `why and Break vectors at the start exempt the whole comment`() {
        val findings =
            lint(
                """
                // why: one
                // two
                // three
                val a = 1

                // Break vectors: one
                // two
                // three
                val b = 1

                /* why: ${text(150)} */
                val c = 1
                """,
            )

        assertThat(findings).isEmpty()
    }

    @Test
    fun `a marker later in the comment or in another case does not exempt it`() {
        val findings =
            lint(
                """
                // one
                // why: two
                // three
                val a = 1

                // Why: ${text(150)}
                val b = 1

                // break vectors: ${text(150)}
                val c = 1
                """,
            )

        assertThat(findings.lines()).containsExactly(1, 6, 9)
    }

    @Test
    fun `slashes inside a string literal are no comment`() {
        val findings = lint("val url = \"https://example.com/${text(150)}\"\n")

        assertThat(findings).isEmpty()
    }

    @Test
    fun `empty comment lines do not count`() {
        val findings =
            lint(
                """
                // one
                //
                // two
                val a = 1
                """,
            )

        assertThat(findings).isEmpty()
    }

    @Test
    fun `the message names the size and the why marker`() {
        val findings = lint("// ${text(150)}\nval a = 1\n")

        assertThat(findings)
            .single()
            .prop(Finding::message)
            .contains("1 lines, 150 characters", "'why:'")
    }

    @Test
    fun `configured limits and prefixes are used`() {
        val configured =
            LongComment(
                TestConfig(
                    "active" to true,
                    "maxLines" to 1,
                    "maxLength" to 10,
                    "exemptPrefixes" to listOf("NOTE:"),
                ),
            )

        val findings =
            lint(
                """
                // one
                // two
                val a = 1

                // ${text(11)}
                val b = 1

                // NOTE: one
                // two
                val c = 1

                // why: ${text(11)}
                val d = 1
                """,
                configured,
            )

        assertThat(findings.lines()).containsExactly(1, 5, 12)
    }
}
