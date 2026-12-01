package com.plcoding.cardigan.tooling.konsist

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.container.KoScope
import com.lemonappdev.konsist.api.declaration.KoFileDeclaration

/**
 * The one place that defines which sources the Konsist checks read.
 */
object CheckedSources {
    const val MAIN = "main"
    const val TEST = "test"
    const val TEST_FIXTURES = "testFixtures"

    const val ROOT_PACKAGE = "com.plcoding.cardigan"

    val modules = listOf("app", "common", "user", "board")

    /** The module and source-set pairs that must each contribute at least one Kotlin file. */
    val expectedPairs: Set<Pair<String, String>> =
        modules.flatMap { listOf(it to MAIN, it to TEST) }.toSet() +
            setOf("common" to TEST_FIXTURES, "user" to TEST_FIXTURES)

    private val sourceSets = setOf(MAIN, TEST, TEST_FIXTURES)

    val all: KoScope by lazy {
        Konsist.scopeFromModules(modules).slice { it.sourceSetName in sourceSets }
    }

    val main: KoScope by lazy { all.slice { it.sourceSetName == MAIN } }

    val mainAndTestFixtures: KoScope by lazy { all.slice { it.sourceSetName in setOf(MAIN, TEST_FIXTURES) } }

    val testAndTestFixtures: KoScope by lazy { all.slice { it.sourceSetName in setOf(TEST, TEST_FIXTURES) } }

    /** The package a module's code lives under: `com.plcoding.cardigan` for `:app`, `com.plcoding.cardigan.<module>` otherwise. */
    fun modulePackage(module: String): String = if (module == "app") ROOT_PACKAGE else "$ROOT_PACKAGE.$module"

    val KoFileDeclaration.packageName: String
        get() = packagee?.name.orEmpty()

    /** True when [this] file's package is the given layer package of its module, or a package below it. */
    fun KoFileDeclaration.isInLayer(layer: String): Boolean = packageName.isUnder("${modulePackage(moduleName)}.$layer")

    /** True when [this] name equals [prefix] or starts with `<prefix>.`; a trailing `.*` is ignored. */
    fun String.isUnder(prefix: String): Boolean {
        val name = removeSuffix(".*")
        return name == prefix || name.startsWith("$prefix.")
    }
}
