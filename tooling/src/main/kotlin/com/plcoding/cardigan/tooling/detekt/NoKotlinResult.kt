package com.plcoding.cardigan.tooling.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.RequiresAnalysisApi
import dev.detekt.api.Rule
import org.jetbrains.kotlin.analysis.api.analyze
import org.jetbrains.kotlin.analysis.api.resolution.singleFunctionCallOrNull
import org.jetbrains.kotlin.analysis.api.resolution.symbol
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtTypeReference

/**
 * Reports every type reference that resolves to `kotlin.Result` and every call to `Result.success` or
 * `Result.failure`, because errors are thrown as the `:common` base exceptions. A project class named
 * `Result` resolves to another class and is not reported.
 */
class NoKotlinResult(
    config: Config,
) : Rule(
        config,
        description = "Errors are thrown as the :common base exceptions. kotlin.Result is not allowed.",
    ),
    RequiresAnalysisApi {
    override fun visitTypeReference(typeReference: KtTypeReference) {
        super.visitTypeReference(typeReference)
        val isResult = analyze(typeReference) { typeReference.type.isClassType(RESULT) }
        if (isResult) report(typeReference, "Type 'kotlin.Result'")
    }

    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        val callable =
            analyze(expression) {
                expression
                    .resolveToCall()
                    ?.singleFunctionCallOrNull()
                    ?.symbol
                    ?.callableId
                    ?.asSingleFqName()
            }
        if (callable in FACTORIES) report(expression, "Call of '$callable'")
    }

    private fun report(
        element: KtElement,
        found: String,
    ) {
        report(Finding(Entity.from(element), "$found is not allowed. Throw a :common base exception instead."))
    }

    private companion object {
        val RESULT = ClassId.topLevel(FqName("kotlin.Result"))
        val FACTORIES = setOf(FqName("kotlin.Result.Companion.success"), FqName("kotlin.Result.Companion.failure"))
    }
}
