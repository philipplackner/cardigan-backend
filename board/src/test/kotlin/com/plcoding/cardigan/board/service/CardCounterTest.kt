package com.plcoding.cardigan.board.service

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.board.domain.model.CardChanges
import com.plcoding.cardigan.common.MutableClock
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.math.BigInteger
import java.time.Duration
import java.time.Instant
import java.util.UUID

class CardCounterTest {
    private val start = Instant.parse("2026-12-16T09:15:30.123Z")
    private val clock = MutableClock(start)
    private val fixture = CardFixture(start)
    private val boardService = BoardService(fixture.boards, fixture.columns, clock, fixture.cards)
    private val columnService = ColumnService(fixture.boards, fixture.columns, clock)
    private val cardService = CardService(fixture.boards, fixture.columns, fixture.cards, fixture.labels, clock)
    private val labelService = LabelService(fixture.labels, clock, fixture.boards, fixture.cards)
    private val owner = UUID.randomUUID()

    enum class BoardWrite {
        BOARD_RENAME,
        COLUMN_CREATE,
        COLUMN_RENAME,
        COLUMN_MOVE,
        COLUMN_DELETE,
        CARD_UPDATE,
        CARD_MOVE,
        CARD_DELETE,
        LABEL_DELETE,
    }

    // tests.md: be-cards C19
    @ParameterizedTest
    @EnumSource
    fun `every write but a card create keeps the board's card counter`(write: BoardWrite) {
        val board = fixture.board(owner, lastCardNumber = 7)
        val first = fixture.column(board)
        val second = fixture.column(board)
        val bug = fixture.label(owner, "Bug")
        fixture.card(first, "A")
        val card = fixture.card(first, "B", bug)
        clock.advanceBy(Duration.ofMinutes(1))

        when (write) {
            BoardWrite.BOARD_RENAME -> boardService.rename(owner, board.id, "Platform")
            BoardWrite.COLUMN_CREATE -> columnService.create(owner, board.id, "Review")
            BoardWrite.COLUMN_RENAME -> columnService.rename(owner, board.id, first.id, "Backlog")
            BoardWrite.COLUMN_MOVE -> columnService.move(owner, board.id, first.id, BigInteger.ONE)
            BoardWrite.COLUMN_DELETE -> columnService.delete(owner, board.id, first.id)
            BoardWrite.CARD_UPDATE -> cardService.update(owner, board.id, card.id, CardChanges(title = "New"))
            BoardWrite.CARD_MOVE -> cardService.move(owner, board.id, card.id, second.id, BigInteger.ZERO)
            BoardWrite.CARD_DELETE -> cardService.delete(owner, board.id, card.id)
            BoardWrite.LABEL_DELETE -> labelService.delete(owner, bug.id)
        }

        val stored = fixture.stored(board)
        assertThat(stored.updatedAt).isEqualTo(clock.instant())
        assertThat(stored.lastCardNumber).isEqualTo(7)
    }
}
