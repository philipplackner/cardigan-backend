package com.plcoding.cardigan.board.service

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.hasMessage
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.prop
import com.plcoding.cardigan.board.domain.exception.CardNotFoundException
import com.plcoding.cardigan.board.domain.exception.ColumnNotFoundException
import com.plcoding.cardigan.board.domain.model.BoardWithColumns
import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.CardChanges
import com.plcoding.cardigan.board.domain.model.LabelColor
import com.plcoding.cardigan.common.domain.exception.FieldOutOfRangeException
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.boot.test.context.SpringBootTest
import java.math.BigInteger
import java.util.UUID
import java.util.concurrent.TimeUnit

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = ["cardigan.board.lock-timeout=5s"],
)
class CardConcurrencyIntegrationTest : BoardIntegrationTest() {
    private lateinit var board: BoardWithColumns
    private val boardId: UUID get() = board.board.id
    private val x: UUID get() = board.columns[0].id
    private val y: UUID get() = board.columns[1].id

    @BeforeEach
    fun createBoard() {
        board = boardService.create(owner, "Roadmap", "CRD")
    }

    private fun createCard(
        columnId: UUID,
        title: String,
    ): Card = cardService.create(owner, boardId, columnId, title)

    private fun label(name: String): UUID = labelService.create(owner, name, LabelColor.RED).id

    private fun setLabels(
        card: Card,
        vararg labelIds: UUID,
    ): Card = cardService.update(owner, boardId, card.id, CardChanges(labelIds = labelIds.toSet()))

    // tests.md: be-cards C45
    @Test
    fun `card update doesn't wait for another reader of its label`() {
        val card = createCard(x, "A")
        val bug = label("Bug")
        val lock = holdLabelLock(bug, strength = "SHARE")

        val outcome =
            try {
                start { setLabels(card, bug) }.get(4, TimeUnit.SECONDS)
            } finally {
                lock.release()
            }

        assertThat(outcome).isInstanceOf<Outcome.Success<Card>>()
        assertThat(storedCard(card)?.labels?.map { it.id }).isEqualTo(listOf(bug))
    }

    // tests.md: be-cards C48
    @Test
    fun `create whose card save fails gives its number back`() {
        createCard(x, "A")
        val before = storedBoard(boardId)
        oneMinuteLater()
        failingCards.failure.failOnSave(1)

        assertFailure { createCard(x, "B") }
            .isInstanceOf<IllegalStateException>()
            .hasMessage("card save failed on purpose")

        assertThat(storedBoard(boardId)).isEqualTo(before)
        val second = createCard(x, "C")
        assertThat(second.number to second.position).isEqualTo(2 to 1)
    }

    // tests.md: be-cards C49
    @Test
    fun `move whose card save fails changes neither column nor the board`() {
        val a = createCard(x, "A")
        listOf("B", "C").forEach { createCard(x, it) }
        listOf("D", "E").forEach { createCard(y, it) }
        val cardsBefore = cardRepository.findAllByBoardId(boardId).toSet()
        val boardBefore = boardService.get(owner, boardId)
        oneMinuteLater()
        failingCards.failure.failOnSave(1)

        assertFailure { cardService.move(owner, boardId, a.id, y, BigInteger.ZERO) }
            .isInstanceOf<IllegalStateException>()
            .hasMessage("card save failed on purpose")

        assertThat(cardRepository.findAllByBoardId(boardId).toSet()).isEqualTo(cardsBefore)
        val boardAfter = boardService.get(owner, boardId)
        assertThat(boardAfter.board).isEqualTo(boardBefore.board)
        assertThat(boardAfter.columns).isEqualTo(boardBefore.columns)
    }

    // tests.md: be-cards C52
    @Test
    fun `later of two waiting label changes replaces the whole set of the earlier one`() {
        val card = createCard(x, "A")
        val one = label("one")
        val two = label("two")
        val three = label("three")
        setLabels(card, one)

        val (first, second) =
            lineUp(
                boardId,
                { setLabels(card, one, two) },
                { setLabels(card, one, three) },
            )

        assertThat(first).isInstanceOf<Outcome.Success<*>>()
        assertThat(second).isInstanceOf<Outcome.Success<*>>()
        assertThat(storedCard(card)?.labels?.map { it.id }).isNotNull().containsExactlyInAnyOrder(one, three)
    }

    // tests.md: be-cards C53
    @Test
    fun `create that waited for the delete of its column finds no column`() {
        val (delete, create) =
            lineUp(
                boardId,
                { columnService.delete(owner, boardId, x) },
                { createCard(x, "A") },
            )

        assertThat(delete).isInstanceOf<Outcome.Success<*>>()
        assertThat(create).failure().isInstanceOf<ColumnNotFoundException>()
        assertThat(cardRepository.findAllByBoardId(boardId)).isEmpty()
        assertThat(boardRepository.findByIdAndOwnerId(boardId, owner)?.lastCardNumber).isEqualTo(0)
    }

    enum class LateChange { UPDATE, MOVE, DELETE }

    // tests.md: be-cards C54
    @ParameterizedTest
    @EnumSource
    fun `change that waited for the delete of its card finds no card`(change: LateChange) {
        val a = createCard(x, "A")
        listOf("B", "C").forEach { createCard(x, it) }

        val (delete, late) =
            lineUp(
                boardId,
                { cardService.delete(owner, boardId, a.id) },
                {
                    when (change) {
                        LateChange.UPDATE -> cardService.update(owner, boardId, a.id, CardChanges(title = "New"))
                        LateChange.MOVE -> cardService.move(owner, boardId, a.id, y, BigInteger.ZERO)
                        LateChange.DELETE -> cardService.delete(owner, boardId, a.id)
                    }
                },
            )

        assertThat(delete).isInstanceOf<Outcome.Success<*>>()
        assertThat(late).failure().isInstanceOf<CardNotFoundException>()
        assertThat(cardsOf(x)).containsExactly("B" to 0, "C" to 1)
        assertThat(cardsOf(y)).isEmpty()
        assertThat(storedCard(a)).isNull()
    }

    // tests.md: be-cards C55
    @Test
    fun `move that waited is checked against the target column as it is then`() {
        val a = createCard(x, "A")
        createCard(y, "D")
        val e = createCard(y, "E")

        val (delete, move) =
            lineUp(
                boardId,
                { cardService.delete(owner, boardId, e.id) },
                { cardService.move(owner, boardId, a.id, y, BigInteger.TWO) },
            )

        assertThat(delete).isInstanceOf<Outcome.Success<*>>()
        val rejected = assertThat(move).failure().isInstanceOf<FieldOutOfRangeException>()
        rejected.prop(FieldOutOfRangeException::field).isEqualTo("position")
        rejected.prop(FieldOutOfRangeException::min).isEqualTo(0L)
        rejected.prop(FieldOutOfRangeException::max).isEqualTo(1L)
        assertThat(cardsOf(x)).containsExactly("A" to 0)
        assertThat(cardsOf(y)).containsExactly("D" to 0)
    }
}
