package com.plcoding.cardigan.board.service

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import com.plcoding.cardigan.board.domain.model.CardChanges
import com.plcoding.cardigan.board.domain.model.LabelColor
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = ["cardigan.board.lock-timeout=5s"],
)
class BoardExportSnapshotIntegrationTest : BoardIntegrationTest() {
    private val changed = AtomicBoolean()

    private fun addColumnWithLabeledCardOnce(boardId: UUID) {
        if (!changed.compareAndSet(false, true)) return
        oneMinuteLater()
        executor
            .submit {
                val column = columnService.create(owner, boardId, "Review")
                val card = cardService.create(owner, boardId, column.id, "B")
                val docs = labelService.create(owner, "Docs", LabelColor.TEAL)
                cardService.update(owner, boardId, card.id, CardChanges(labelIds = setOf(docs.id)))
            }.get(10, TimeUnit.SECONDS)
    }

    // tests.md: be-import-export C45
    @Test
    fun `export leaves out everything that was added while it ran`() {
        val created = boardService.create(owner, "Roadmap", "CRD")
        val boardId = created.board.id
        val bug = labelService.create(owner, "Bug", LabelColor.RED)
        val card = cardService.create(owner, boardId, created.columns[0].id, "A")
        cardService.update(owner, boardId, card.id, CardChanges(labelIds = setOf(bug.id)))
        val before = boardService.get(owner, boardId)
        failingColumns.afterFindAllByBoard = { addColumnWithLabeledCardOnce(boardId) }

        val during = exportService.export(owner, boardId).content

        assertThat(changed.get()).isTrue()
        assertThat(during).isEqualTo(before)
        val after = exportService.export(owner, boardId).content
        assertThat(after.columns.map { it.name }).containsExactly("To do", "In progress", "Done", "Review")
        assertThat(after.cards.associate { card -> card.title to card.labels.map { it.name } })
            .isEqualTo(mapOf("A" to listOf("Bug"), "B" to listOf("Docs")))
    }
}
