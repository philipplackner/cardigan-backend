package com.plcoding.cardigan.tooling.konsist

import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import com.lemonappdev.konsist.api.verify.assertFalse
import com.plcoding.cardigan.tooling.konsist.CheckedSources.isInLayer
import com.plcoding.cardigan.tooling.konsist.CheckedSources.isUnder
import com.plcoding.cardigan.tooling.konsist.CheckedSources.modulePackage
import org.junit.jupiter.api.Test

class DomainLayerTest {
    @Test
    fun `domain packages import only kotlin, java, their own domain and the common domain`() {
        CheckedSources.mainAndTestFixtures.files
            .filter { it.isInLayer("domain") }
            .assertFalse { file ->
                val allowed = allowedPrefixes(file)
                file.imports.any { import -> allowed.none { import.name.isUnder(it) } }
            }
    }

    private fun allowedPrefixes(file: KoFileDeclaration): List<String> =
        buildList {
            add("kotlin")
            add("java")
            add("${modulePackage(file.moduleName)}.domain")
            add("${CheckedSources.ROOT_PACKAGE}.common.domain")
            if (file.moduleName == "board") add("com.ibm.icu")
        }
}
