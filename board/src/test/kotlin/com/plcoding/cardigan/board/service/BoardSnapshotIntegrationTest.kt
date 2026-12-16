package com.plcoding.cardigan.board.service

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import com.plcoding.cardigan.board.domain.model.BoardSummary
import com.plcoding.cardigan.board.domain.model.BoardWithColumns
import com.plcoding.cardigan.board.domain.model.Card
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = ["cardigan.board.lock-timeout=5s"],
)
class BoardSnapshotIntegrationTest : BoardIntegrationTest() {
    private lateinit var before: BoardWithColumns
    private val boardId: UUID get() = before.board.id

    private val changed = AtomicBoolean()
    private lateinit var changedAt: Instant

    @BeforeEach
    fun createBoardWithTwoCards() {
        val board = boardService.create(owner, "Roadmap", "CRD")
        val cards = listOf("A", "B").map { cardService.create(owner, board.board.id, board.columns[0].id, it) }
        val stored = checkNotNull(boardRepository.findByIdAndOwnerId(board.board.id, owner))
        before = BoardWithColumns(stored, board.columns, cards)
    }

    private fun addColumnWithCardOnce() {
        if (!changed.compareAndSet(false, true)) return
        changedAt = oneMinuteLater()
        executor
            .submit {
                val column = columnService.create(owner, boardId, "Review")
                cardService.create(owner, boardId, column.id, "C")
            }.get(10, TimeUnit.SECONDS)
    }

    private fun List<Card>.titles() = map { it.title }.toSet()

    // tests.md: be-cards C57
    @Test
    fun `board with its columns and cards is read as one snapshot`() {
        failingColumns.afterFindAllByBoard = ::addColumnWithCardOnce
        failingCards.afterFindAllByBoard = ::addColumnWithCardOnce

        val during = boardService.get(owner, boardId)

        assertThat(changed.get()).isTrue()
        assertThat(during).isEqualTo(before)
        val after = boardService.get(owner, boardId)
        assertThat(after.board.updatedAt).isEqualTo(changedAt)
        assertThat(after.columns.map { it.name }).containsExactly("To do", "In progress", "Done", "Review")
        assertThat(after.cards.titles()).isEqualTo(setOf("A", "B", "C"))
    }

    // tests.md: be-cards C57
    @Test
    fun `board list and its card counts are read as one snapshot`() {
        failingCards.beforeCountByBoards = ::addColumnWithCardOnce

        val during = boardService.listSummaries(owner)

        assertThat(changed.get()).isTrue()
        assertThat(during).containsExactly(BoardSummary(before.board, cardCount = 2))
        val after = boardService.listSummaries(owner).single()
        assertThat(after.board.updatedAt).isEqualTo(changedAt)
        assertThat(after.cardCount).isEqualTo(3)
    }
}
