package com.plcoding.cardigan.board.service

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.hasMessage
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isTrue
import com.plcoding.cardigan.board.domain.model.Board
import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.CardChanges
import com.plcoding.cardigan.board.domain.model.Column
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.model.LabelColor
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import java.math.BigInteger
import java.sql.SQLException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = ["cardigan.board.lock-timeout=5s"],
)
class LabelDeleteIntegrationTest : BoardIntegrationTest() {
    private fun label(name: String = "Bug"): Label = labelService.create(owner, name, LabelColor.RED)

    private fun attach(
        card: Card,
        label: Label,
    ): Card = cardService.update(owner, card.boardId, card.id, CardChanges(labelIds = setOf(label.id)))

    enum class Write { CARD_CREATE, CARD_UPDATE, CARD_MOVE, CARD_DELETE, LABEL_DELETE }

    // tests.md: be-cards C47
    @ParameterizedTest
    @EnumSource
    fun `write that waited for the board uses the time after its wait`(write: Write) {
        val board = boardService.create(owner, "Roadmap", "CRD")
        val boardId = board.board.id
        val (x, y) = board.columns.map { it.id }
        val bug = label()
        val card = attach(cardService.create(owner, boardId, x, "A"), bug)
        val lock = holdBoardLock(boardId)
        val later: Instant
        val operation =
            start<Unit> {
                when (write) {
                    Write.CARD_CREATE -> cardService.create(owner, boardId, x, "B")
                    Write.CARD_UPDATE -> cardService.update(owner, boardId, card.id, CardChanges(title = "New"))
                    Write.CARD_MOVE -> cardService.move(owner, boardId, card.id, y, BigInteger.ZERO)
                    Write.CARD_DELETE -> cardService.delete(owner, boardId, card.id)
                    Write.LABEL_DELETE -> labelService.delete(owner, bug.id)
                }
            }

        try {
            awaitWaiting(operation)
            later = oneMinuteLater()
        } finally {
            lock.release()
        }

        assertThat(operation.get(10, TimeUnit.SECONDS)).isInstanceOf<Outcome.Success<*>>()
        assertThat(storedBoard(boardId).board?.updatedAt).isEqualTo(later)
        when (write) {
            Write.CARD_CREATE -> {
                val created = cardRepository.findAllByColumnId(x).single { it.title == "B" }
                assertThat(created.createdAt to created.updatedAt).isEqualTo(later to later)
            }

            Write.CARD_UPDATE, Write.CARD_MOVE, Write.LABEL_DELETE -> {
                assertThat(storedCard(card)?.updatedAt).isEqualTo(later)
            }

            Write.CARD_DELETE -> {
                assertThat(cardsOf(x)).isEmpty()
            }
        }
    }

    // tests.md: be-cards C50
    @Test
    fun `label delete whose second board save fails changes nothing`() {
        val bug = label()
        val boardIds =
            listOf("AA", "BB").map { key ->
                val board = boardService.create(owner, "Roadmap", key)
                attach(cardService.create(owner, board.board.id, board.columns[0].id, "A"), bug)
                board.board.id
            }
        val before = boardIds.map { storedBoard(it) }
        oneMinuteLater()
        failingBoards.failure.failOnSave(2)

        assertFailure { labelService.delete(owner, bug.id) }
            .isInstanceOf<IllegalStateException>()
            .hasMessage("board save failed on purpose")

        assertThat(labelService.list(owner)).containsExactly(bug)
        assertThat(boardIds.map { storedBoard(it) }).isEqualTo(before)
    }

    private fun boardWithCard(
        id: UUID,
        key: String,
    ): Card {
        val columnId = UUID.randomUUID()
        inTransaction {
            boardRepository.save(Board(id, owner, "Roadmap", key, START, START))
            columnRepository.save(Column(columnId, id, "To do", 0, START, START))
        }
        return cardService.create(owner, id, columnId, "A")
    }

    private fun isLocked(boardId: UUID): Boolean =
        try {
            jdbcTemplate.queryForList("SELECT id FROM board_service.boards WHERE id = ? FOR UPDATE NOWAIT", boardId)
            false
        } catch (e: DataAccessException) {
            if ((e.rootCause as? SQLException)?.sqlState != LOCK_NOT_AVAILABLE) throw e
            true
        }

    private fun assertLockOnOtherBoardWhileDeleteWaits(
        held: UUID,
        other: UUID,
        locked: Boolean,
    ) {
        val bug = label()
        val firstCard = boardWithCard(FIRST_BOARD, "AA")
        val secondCard = boardWithCard(SECOND_BOARD, "BB")
        attach(secondCard, bug)
        attach(firstCard, bug)
        val lock = holdBoardLock(held)
        val delete = start { labelService.delete(owner, bug.id) }

        try {
            awaitWaiting(delete)
            if (locked) assertThat(isLocked(other)).isTrue() else assertThat(isLocked(other)).isFalse()
        } finally {
            lock.release()
        }

        assertThat(delete.get(10, TimeUnit.SECONDS)).isInstanceOf<Outcome.Success<*>>()
        assertThat(labelService.list(owner)).isEmpty()
    }

    // tests.md: be-cards C56
    @Test
    fun `label delete waiting for the board with the higher ID has locked the lower one`() {
        assertLockOnOtherBoardWhileDeleteWaits(held = SECOND_BOARD, other = FIRST_BOARD, locked = true)
    }

    // tests.md: be-cards C56
    @Test
    fun `label delete waiting for the board with the lower ID has not locked the higher one`() {
        assertLockOnOtherBoardWhileDeleteWaits(held = FIRST_BOARD, other = SECOND_BOARD, locked = false)
    }

    private companion object {
        val FIRST_BOARD: UUID = UUID.fromString("10000000-0000-4000-8000-000000000000")
        val SECOND_BOARD: UUID = UUID.fromString("20000000-0000-4000-8000-000000000000")
        const val LOCK_NOT_AVAILABLE = "55P03"
    }
}
