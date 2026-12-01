package com.plcoding.cardigan.tooling.konsist

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isNotEmpty
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class SourceSetTest {
    @Test
    fun `every module has a main and a test source folder`() {
        val rootDir = Path.of(requiredProperty("cardigan.rootDir"))
        val moduleDirs = requiredProperty("cardigan.moduleDirs").split(',').filter { it.isNotBlank() }
        assertThat(moduleDirs, "module folders passed by the konsist task").isNotEmpty()

        val missing =
            moduleDirs.flatMap { moduleDir ->
                requiredFolders
                    .filterNot { Files.isDirectory(rootDir.resolve(moduleDir).resolve(it)) }
                    .map { ":${moduleDir.replace('/', ':')} has no $it folder" }
            }

        assertThat(missing, "modules without a main or test source folder").isEmpty()
    }

    @Test
    fun `every checked source set contributes Kotlin files`() {
        val present =
            CheckedSources.all.files
                .map { it.moduleName to it.sourceSetName }
                .toSet()

        val missing =
            (CheckedSources.expectedPairs - present)
                .sortedWith(compareBy({ it.first }, { it.second }))
                .map { (module, sourceSet) -> ":$module has no Kotlin file in source set $sourceSet" }

        assertThat(missing, "checked source sets without Kotlin files").isEmpty()
    }

    private fun requiredProperty(name: String): String =
        checkNotNull(
            System.getProperty(name),
        ) { "System property $name is missing; run the checks with ./gradlew konsist" }

    private companion object {
        val requiredFolders = listOf("src/main/kotlin", "src/test/kotlin")
    }
}
