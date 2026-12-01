package com.plcoding.cardigan.tooling.konsist

import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import com.lemonappdev.konsist.api.verify.assertTrue
import com.plcoding.cardigan.tooling.konsist.CheckedSources.modulePackage
import com.plcoding.cardigan.tooling.konsist.CheckedSources.packageName
import org.junit.jupiter.api.Test

class TestPackageTest {
    @Test
    fun `test files sit in packages that exist in the module's main sources`() {
        val mainPackages =
            CheckedSources.main.files
                .groupBy({ it.moduleName }, { it.packageName })
                .mapValues { (_, packages) -> packages.toSet() }

        CheckedSources.testAndTestFixtures.files
            .filterNot { it.isInExemptPackage() }
            .assertTrue { it.packageName in mainPackages[it.moduleName].orEmpty() }
    }

    private fun KoFileDeclaration.isInExemptPackage(): Boolean {
        val root = modulePackage(moduleName)
        val exempt =
            buildSet {
                add(root)
                add("$root.fake")
                if (moduleName == "app") add("$root.testapi")
            }
        return packageName in exempt
    }
}
