import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import groovy.json.JsonSlurper
import org.junit.jupiter.api.Test

class SarifFindingTest {
    private fun parse(json: String) = SarifFinding.of(JsonSlurper().parseText(json) as Map<*, *>)

    private fun result(
        ruleId: String,
        level: String? = null,
    ) = """
        {
          "ruleId": "$ruleId",
          ${level?.let { "\"level\": \"$it\"," }.orEmpty()}
          "message": { "text": "msg $ruleId" },
          "locations": [{ "physicalLocation": {
            "artifactLocation": { "uri": "a/B.kt" },
            "region": { "startLine": 7 }
          } }]
        }
        """

    private fun rule(
        id: String,
        level: String?,
    ) = """{ "id": "$id"${level?.let { ", \"defaultConfiguration\": { \"level\": \"$it\" }" }.orEmpty()} }"""

    private fun run(
        rules: List<String>,
        results: List<String>,
    ) = """{ "tool": { "driver": { "rules": [${rules.joinToString()}] } }, "results": [${results.joinToString()}] }"""

    @Test
    fun `a result without a level takes the level of its rule`() {
        val findings =
            parse(
                """{ "runs": [${run(
                    rules = listOf(rule("x.Error", "error"), rule("x.Warn", "warning")),
                    results = listOf(result("x.Error"), result("x.Warn")),
                )}] }""",
            )

        assertThat(findings.map { it.ruleId to it.isError }).containsExactly("x.Error" to true, "x.Warn" to false)
    }

    @Test
    fun `the level of a result wins over the level of its rule`() {
        val findings =
            parse("""{ "runs": [${run(listOf(rule("x.R", "error")), listOf(result("x.R", level = "warning")))}] }""")

        assertThat(findings.map { it.isError }).containsExactly(false)
    }

    @Test
    fun `a result with no level anywhere is a warning`() {
        val findings = parse("""{ "runs": [${run(listOf(rule("x.R", null)), listOf(result("x.Unknown")))}] }""")

        assertThat(findings.map { it.level }).containsExactly("warning")
    }

    @Test
    fun `rule levels are looked up per run`() {
        val findings =
            parse(
                """{ "runs": [
                    ${run(listOf(rule("x.R", "error")), listOf(result("x.R")))},
                    ${run(listOf(rule("x.R", "warning")), listOf(result("x.R")))}
                ] }""",
            )

        assertThat(findings.map { it.isError }).containsExactly(true, false)
    }

    @Test
    fun `location and message come from the result`() {
        val findings = parse("""{ "runs": [${run(listOf(rule("x.R", "error")), listOf(result("x.R")))}] }""")

        assertThat(findings.map { it.location to it.message }).containsExactly("a/B.kt:7" to "msg x.R")
    }

    @Test
    fun `a report without runs has no findings`() {
        assertThat(parse("""{ "version": "2.1.0" }""")).isEmpty()
    }
}
