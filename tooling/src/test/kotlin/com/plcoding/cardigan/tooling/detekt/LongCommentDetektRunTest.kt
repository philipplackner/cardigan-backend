package com.plcoding.cardigan.tooling.detekt

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import dev.detekt.api.Issue
import dev.detekt.api.Severity
import dev.detekt.tooling.api.DetektProvider
import dev.detekt.tooling.api.IssuesFound
import dev.detekt.tooling.dsl.ProcessingSpecBuilder
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/** Runs detekt's engine in-process with the shared `config/detekt/detekt.yml` and checks `cardigan:LongComment`. */
class LongCommentDetektRunTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `a long comment in main and test sources is a warning`() {
        val comment = "// one\n// two\n// three\n"
        write("sample/src/main/kotlin/Sample.kt", "package sample\n\n${comment}val a = 1\n")
        write("sample/src/test/kotlin/SampleTest.kt", "package sample\n\n${comment}val b = 1\n")

        val findings = runDetekt().filter { it.ruleInstance.id == "LongComment" }

        assertThat(findings.map { it.fileName() to it.severity })
            .containsExactly("Sample.kt" to Severity.Warning, "SampleTest.kt" to Severity.Warning)
    }

    @Test
    fun `a long comment starting with why is not reported`() {
        write("sample/src/main/kotlin/Sample.kt", "package sample\n\n// why: one\n// two\n// three\nval a = 1\n")

        val findings = runDetekt().filter { it.ruleInstance.id == "LongComment" }

        assertThat(findings).isEmpty()
    }

    private fun write(
        relativePath: String,
        content: String,
    ) {
        val file = root.resolve(relativePath)
        file.parent.createDirectories()
        file.writeText(content)
    }

    private fun runDetekt(): List<Issue> {
        val log = StringBuilder()
        val spec =
            ProcessingSpecBuilder()
                .apply {
                    project {
                        inputPaths = listOf(root)
                        basePath = root
                    }
                    config {
                        configPaths = listOf(sharedConfig)
                        useDefaultConfig = true
                    }
                    logging {
                        outputChannel = log
                        errorChannel = log
                    }
                }.build()

        val result =
            DetektProvider
                .load()
                .get(spec)
                .run()

        val error = result.error
        if (error != null && error !is IssuesFound) {
            throw AssertionError("detekt did not finish its analysis: $error\n$log", error)
        }
        return checkNotNull(result.container) { "detekt returned no result\n$log" }
            .issues
            .sortedWith(compareBy({ it.fileName() }, { it.location.source.line }))
    }

    private fun Issue.fileName(): String =
        location.path.fileName
            .toString()

    private companion object {
        // Gradle runs the tests with the module directory, `tooling/`, as working directory.
        val sharedConfig: Path = Path("..", "config", "detekt", "detekt.yml").toAbsolutePath().normalize()
    }
}
