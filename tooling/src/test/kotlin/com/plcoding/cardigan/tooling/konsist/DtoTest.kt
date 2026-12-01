package com.plcoding.cardigan.tooling.konsist

import com.lemonappdev.konsist.api.declaration.KoClassDeclaration
import com.lemonappdev.konsist.api.verify.assertFalse
import com.lemonappdev.konsist.api.verify.assertTrue
import com.plcoding.cardigan.tooling.konsist.CheckedSources.isInLayer
import org.junit.jupiter.api.Test

class DtoTest {
    @Test
    fun `dto packages hold only data classes, enum classes and PatchRequest subclasses`() {
        CheckedSources.main
            .classesAndInterfacesAndObjects(includeNested = false)
            .filter { it.containingFile.isInLayer(DTO_LAYER) }
            .assertTrue { it is KoClassDeclaration && it.isDtoShaped() }
    }

    @Test
    fun `classes in dto packages are named Dto or Request`() {
        CheckedSources.main
            .classes(includeNested = false)
            .filter { it.containingFile.isInLayer(DTO_LAYER) }
            .assertTrue { it.hasDtoName() }
    }

    @Test
    fun `classes named Dto or Request live in a dto package`() {
        CheckedSources.main
            .classes(includeNested = true)
            .filter { it.hasDtoName() && !it.hasPrivateModifier && it.fullyQualifiedName != PATCH_REQUEST }
            .assertTrue { it.containingFile.isInLayer(DTO_LAYER) }
    }

    private fun KoClassDeclaration.isDtoShaped(): Boolean =
        hasDataModifier || hasEnumModifier || parentClass?.name == PATCH_REQUEST_NAME

    private fun KoClassDeclaration.hasDtoName(): Boolean = name.endsWith("Dto") || name.endsWith("Request")

    private companion object {
        const val DTO_LAYER = "api.dto"
        const val PATCH_REQUEST_NAME = "PatchRequest"
        const val PATCH_REQUEST = "com.plcoding.cardigan.common.api.validation.PatchRequest"
    }
}
