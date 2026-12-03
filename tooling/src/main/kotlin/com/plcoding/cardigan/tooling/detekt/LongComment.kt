package com.plcoding.cardigan.tooling.detekt

import com.intellij.psi.PsiComment
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.PsiTreeUtil
import dev.detekt.api.Config
import dev.detekt.api.Configuration
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.api.config
import org.jetbrains.kotlin.kdoc.psi.api.KDoc
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtFile

/**
 * Reports `//` and `/* */` comments that are long, because long comments tend to describe what the code does.
 * `//` comments on directly consecutive lines, each on its own line, count as one comment. A comment that
 * starts with one of [exemptPrefixes] explains a reason the code can't show and is never reported.
 */
class LongComment(
    config: Config,
) : Rule(
        config,
        description = "Comments explain why, in one short line. Long comments usually describe what the code does.",
    ) {
    @Configuration("most non-empty lines a comment may have")
    private val maxLines: Int by config(DEFAULT_MAX_LINES)

    @Configuration("most characters a comment's text may have, its lines joined by one space")
    private val maxLength: Int by config(DEFAULT_MAX_LENGTH)

    @Configuration("a comment whose text starts with one of these is never reported")
    private val exemptPrefixes: List<String> by config(DEFAULT_EXEMPT_PREFIXES)

    override fun visitKtFile(file: KtFile) {
        super.visitKtFile(file)
        commentGroups(file).forEach(::check)
    }

    private fun commentGroups(file: KtFile): List<List<PsiComment>> {
        val comments =
            PsiTreeUtil
                .findChildrenOfType(file, PsiComment::class.java)
                .filter { it !is KDoc && (it.isLineComment() || it.tokenType == KtTokens.BLOCK_COMMENT) }
                .sortedBy { it.textRange.startOffset }
        val grouped = mutableSetOf<PsiComment>()
        return comments.mapNotNull { comment ->
            if (comment in grouped) return@mapNotNull null
            val group = mutableListOf(comment)
            if (comment.isLineComment() && comment.startsLine()) {
                var next = comment.nextLineComment()
                while (next != null) {
                    group += next
                    next = next.nextLineComment()
                }
            }
            grouped += group
            group
        }
    }

    private fun check(group: List<PsiComment>) {
        val lines = group.flatMap { it.textLines() }.filter { it.isNotEmpty() }
        if (lines.isEmpty() || exemptPrefixes.any { lines.first().startsWith(it) }) return
        val length = lines.joinToString(" ").length
        if (lines.size <= maxLines && length <= maxLength) return
        report(
            Finding(
                Entity.from(group.first()),
                "Long comment (${lines.size} lines, $length characters). If it explains why, start it with " +
                    "'why:'. Otherwise remove it or shorten it to one line.",
            ),
        )
    }

    private fun PsiComment.isLineComment() = tokenType == KtTokens.EOL_COMMENT

    private fun PsiComment.startsLine(): Boolean {
        val previous = PsiTreeUtil.prevLeaf(this, true) ?: return true
        val startsFile = PsiTreeUtil.prevLeaf(previous, true) == null
        return previous is PsiWhiteSpace && (previous.textContains('\n') || startsFile)
    }

    private fun PsiComment.nextLineComment(): PsiComment? =
        (PsiTreeUtil.nextLeaf(this, true) as? PsiWhiteSpace)
            ?.takeIf { gap -> gap.text.count { it == '\n' } == 1 }
            ?.let { PsiTreeUtil.nextLeaf(it, true) as? PsiComment }
            ?.takeIf { it !is KDoc && it.isLineComment() }

    private fun PsiComment.textLines(): List<String> =
        if (isLineComment()) {
            listOf(text.removePrefix("//").trim())
        } else {
            text
                .removePrefix("/*")
                .removeSuffix("*/")
                .lines()
                .map {
                    it
                        .trim()
                        .removePrefix("*")
                        .trim()
                }
        }

    private companion object {
        const val DEFAULT_MAX_LINES = 2
        const val DEFAULT_MAX_LENGTH = 149
        val DEFAULT_EXEMPT_PREFIXES = listOf("why:", "Break vectors:")
    }
}
