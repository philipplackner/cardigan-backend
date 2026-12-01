package com.plcoding.cardigan.tooling.konsist

import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import com.lemonappdev.konsist.api.verify.assertFalse
import com.plcoding.cardigan.tooling.konsist.CheckedSources.isInLayer
import com.plcoding.cardigan.tooling.konsist.CheckedSources.isUnder
import com.plcoding.cardigan.tooling.konsist.CheckedSources.modulePackage
import org.junit.jupiter.api.Test

class LayerImportsTest {
    @Test
    fun `api packages import no infra package, persistence or HTTP client API`() {
        CheckedSources.main.files
            .filter { it.isInLayer("api") }
            .assertFalse { it.importsAny(projectLayers("infra") + apiForbiddenLibraries) }
    }

    @Test
    fun `service packages import no infra or api package`() {
        CheckedSources.main.files
            .filter { it.isInLayer("service") }
            .assertFalse { it.importsAny(projectLayers("infra") + projectLayers("api")) }
    }

    private fun KoFileDeclaration.importsAny(prefixes: List<String>): Boolean =
        imports.any { import -> prefixes.any { import.name.isUnder(it) } }

    private fun projectLayers(layer: String): List<String> =
        CheckedSources.modules.map { "${modulePackage(it)}.$layer" }

    private companion object {
        val apiForbiddenLibraries =
            listOf(
                "jakarta.persistence",
                "org.springframework.data",
                "org.springframework.jdbc",
                "java.sql",
                "org.springframework.web.client",
                "org.springframework.web.service",
            )
    }
}
