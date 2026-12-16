package com.plcoding.cardigan.board.service

import assertk.Assert
import assertk.all
import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotIn
import assertk.assertions.prop
import com.plcoding.cardigan.board.domain.exception.BoardNotFoundException
import com.plcoding.cardigan.board.domain.exception.CardNotFoundException
import com.plcoding.cardigan.board.domain.exception.ColumnNotFoundException
import com.plcoding.cardigan.board.domain.exception.LabelNotFoundException
import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.CardChanges
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.common.MutableClock
import com.plcoding.cardigan.common.domain.exception.FieldOutOfRangeException
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.math.BigInteger
import java.time.Duration
import java.time.Instant
import java.util.UUID

class CardServiceTest {
    private val start = Instant.parse("2026-12-16T09:15:30.123Z")
    private val clock = MutableClock(start)
    private val fixture = CardFixture(start)
    private val boards = fixture.boards
    private val cards = fixture.cards
    private val service = CardService(boards, fixture.columns, cards, fixture.labels, clock)

    private val ann = UUID.randomUUID()
    private val bob = UUID.randomUUID()

    private fun oneMinuteLater(): Instant {
        clock.advanceBy(Duration.ofMinutes(1))
        return clock.instant()
    }

    private fun Card.withLabelsInIdOrder(): Card = copy(labels = labels.sortedBy { it.id.toString() })

    private fun Assert<Throwable>.isOutOfRange(max: Long) =
        isInstanceOf<FieldOutOfRangeException>().all {
            prop(FieldOutOfRangeException::field).isEqualTo("position")
            prop(FieldOutOfRangeException::min).isEqualTo(0L)
            prop(FieldOutOfRangeException::max).isEqualTo(max)
        }

    // tests.md: be-cards C17
    @Test
    fun `create appends a card with the board's next number and touches only the board`() {
        val board = fixture.board(ann)
        val first = fixture.column(board)
        val second = fixture.column(board)
        fixture.card(first, "A")
        fixture.card(first, "B")
        fixture.card(second, "C")
        val cardsBefore = cards.all
        val boardBefore = fixture.stored(board)
        assertThat(boardBefore.lastCardNumber).isEqualTo(3)
        val later = oneMinuteLater()

        val created = service.create(ann, board.id, first.id, "Fix login")

        assertThat(created).isEqualTo(
            Card(
                id = created.id,
                boardId = board.id,
                columnId = first.id,
                number = 4,
                title = "Fix login",
                description = "",
                labels = emptyList(),
                position = 2,
                createdAt = later,
                updatedAt = later,
            ),
        )
        assertThat(created.id).isNotIn(*cardsBefore.map { it.id }.toTypedArray())
        assertThat(cards.all).isEqualTo(cardsBefore + created)
        assertThat(fixture.stored(board)).isEqualTo(boardBefore.copy(lastCardNumber = 4, updatedAt = later))
    }

    // tests.md: be-cards C18
    @Test
    fun `numbers follow the board's counter, not the cards that exist`() {
        val board = fixture.board(ann, lastCardNumber = 109)
        val column = fixture.column(board)

        val numbers = listOf("A", "B").map { service.create(ann, board.id, column.id, it).number }

        assertThat(numbers).isEqualTo(listOf(110, 111))
    }

    // tests.md: be-cards C20
    @ParameterizedTest
    @MethodSource("movesWithinFourCards")
    fun `move within a column gives the order of a removed and inserted card`(
        from: Int,
        to: Int,
    ) {
        val board = fixture.board(ann)
        val column = fixture.column(board)
        val other = fixture.column(board)
        val before = listOf("A", "B", "C", "D").map { fixture.card(column, it) }
        val otherBefore = listOf("E", "F").map { fixture.card(other, it) }
        oneMinuteLater()

        val result = service.move(ann, board.id, before[from].id, column.id, to.toBigInteger())

        val expected =
            (before - before[from])
                .toMutableList()
                .apply { add(to, before[from]) }
                .atTheirIndex()
        assertThat(result).isEqualTo(expected)
        assertThat(cards.findAllByColumnId(column.id)).isEqualTo(expected)
        assertThat(cards.findAllByColumnId(other.id)).isEqualTo(otherBefore)
    }

    // tests.md: be-cards C21
    @ParameterizedTest
    @MethodSource("movesIntoThreeCards")
    fun `move to another column closes the gap and makes room, and only the moved card gets a new time`(
        from: Int,
        to: Int,
    ) {
        val board = fixture.board(ann)
        val source = fixture.column(board)
        val target = fixture.column(board)
        val third = fixture.column(board)
        val sourceBefore = listOf("A", "B", "C").map { fixture.card(source, it) }
        val targetBefore = listOf("D", "E", "F").map { fixture.card(target, it) }
        val thirdBefore = listOf("G", "H").map { fixture.card(third, it) }
        val later = oneMinuteLater()
        val moving = sourceBefore[from]

        val result = service.move(ann, board.id, moving.id, target.id, to.toBigInteger())

        val moved = moving.copy(columnId = target.id, updatedAt = later)
        val expectedSource = (sourceBefore - moving).atTheirIndex()
        val expectedTarget =
            targetBefore
                .toMutableList()
                .apply { add(to, moved) }
                .atTheirIndex()
        assertThat(result).isEqualTo(expectedSource + expectedTarget)
        assertThat(cards.findAllByColumnId(source.id)).isEqualTo(expectedSource)
        assertThat(cards.findAllByColumnId(target.id)).isEqualTo(expectedTarget)
        assertThat(cards.findAllByColumnId(third.id)).isEqualTo(thirdBefore)
    }

    private fun List<Card>.atTheirIndex() = mapIndexed { index, card -> card.copy(position = index) }

    // tests.md: be-cards C22
    @ParameterizedTest
    @ValueSource(strings = ["4294967296", "18446744073709551616"])
    fun `position that would wrap to a valid Int is out of range`(position: String) {
        val board = fixture.board(ann)
        val column = fixture.column(board)
        val other = fixture.column(board)
        val card = fixture.card(column, "A")
        fixture.card(column, "B")
        fixture.card(other, "C")
        fixture.card(other, "D")
        val cardsBefore = cards.all
        val boardsBefore = boards.all
        oneMinuteLater()

        assertFailure { service.move(ann, board.id, card.id, column.id, BigInteger(position)) }.isOutOfRange(max = 1)
        assertFailure { service.move(ann, board.id, card.id, other.id, BigInteger(position)) }.isOutOfRange(max = 2)

        assertThat(cards.all).isEqualTo(cardsBefore)
        assertThat(boards.all).isEqualTo(boardsBefore)
    }

    enum class SameValues { NOTHING_SENT, ALL_AS_STORED, ONLY_STORED_LABELS, NO_LABELS_AGAIN, CURRENT_PLACE }

    // tests.md: be-cards C23
    @ParameterizedTest
    @EnumSource
    fun `change that changes nothing returns the stored data and writes nothing`(case: SameValues) {
        val board = fixture.board(ann)
        val column = fixture.column(board)
        val bug = fixture.label(ann, "Bug")
        val api = fixture.label(ann, "api")
        val card = fixture.card(column, "Fix login", bug, api, description = "Steps")
        val plain = fixture.card(column, "Plain")
        val storedIds = setOf(api.id, bug.id)
        val cardsBefore = cards.all
        val boardsBefore = boards.all
        val saves = cards.saveCount to boards.saveCount
        oneMinuteLater()

        fun update(
            target: Card,
            changes: CardChanges,
        ) = listOf(service.update(ann, board.id, target.id, changes))

        val (result, expected) =
            when (case) {
                SameValues.NOTHING_SENT -> {
                    update(card, CardChanges()) to listOf(card)
                }

                SameValues.ALL_AS_STORED -> {
                    update(card, CardChanges("Fix login", "Steps", storedIds)) to listOf(card)
                }

                SameValues.ONLY_STORED_LABELS -> {
                    update(card, CardChanges(labelIds = storedIds)) to listOf(card)
                }

                SameValues.NO_LABELS_AGAIN -> {
                    update(plain, CardChanges(labelIds = emptySet())) to listOf(plain)
                }

                SameValues.CURRENT_PLACE -> {
                    service.move(ann, board.id, plain.id, column.id, BigInteger.ONE) to listOf(card, plain)
                }
            }

        assertThat(result.map { it.withLabelsInIdOrder() }).isEqualTo(expected.map { it.withLabelsInIdOrder() })
        assertThat(cards.saveCount to boards.saveCount).isEqualTo(saves)
        assertThat(cards.all).isEqualTo(cardsBefore)
        assertThat(boards.all).isEqualTo(boardsBefore)
    }

    enum class SingleChange { TITLE_LETTER_CASE, DESCRIPTION, LABEL_ADDED, LABELS_REMOVED, LABEL_SWAPPED }

    // tests.md: be-cards C24
    @ParameterizedTest
    @EnumSource
    fun `one differing field is a change of that field and moves the card's and the board's time`(case: SingleChange) {
        val board = fixture.board(ann)
        val bug = fixture.label(ann, "Bug")
        val api = fixture.label(ann, "api")
        val card = fixture.card(fixture.column(board), "fix login", bug, description = "Steps")
        val boardBefore = fixture.stored(board)
        val later = oneMinuteLater()
        val (changes, changed) =
            when (case) {
                SingleChange.TITLE_LETTER_CASE -> {
                    CardChanges(title = "Fix login") to card.copy(title = "Fix login")
                }

                SingleChange.DESCRIPTION -> {
                    CardChanges(description = "New") to card.copy(description = "New")
                }

                SingleChange.LABEL_ADDED -> {
                    CardChanges(labelIds = setOf(bug.id, api.id)) to card.copy(labels = listOf(bug, api))
                }

                SingleChange.LABELS_REMOVED -> {
                    CardChanges(labelIds = emptySet()) to card.copy(labels = emptyList())
                }

                SingleChange.LABEL_SWAPPED -> {
                    CardChanges(labelIds = setOf(api.id)) to card.copy(labels = listOf(api))
                }
            }

        val result = service.update(ann, board.id, card.id, changes)

        val expected = changed.copy(updatedAt = later).withLabelsInIdOrder()
        assertThat(result.withLabelsInIdOrder()).isEqualTo(expected)
        assertThat(fixture.stored(card).withLabelsInIdOrder()).isEqualTo(expected)
        assertThat(fixture.stored(board)).isEqualTo(boardBefore.copy(updatedAt = later))
    }

    // tests.md: be-cards C25
    @Test
    fun `sets of only own labels and the empty set are accepted`() {
        val board = fixture.board(ann)
        val bug = fixture.label(ann, "Bug")
        val api = fixture.label(ann, "api")
        val card = fixture.card(fixture.column(board), "Fix login")
        val own = setOf(bug.id, api.id)

        service.requireLabels(ann, own)
        service.requireLabels(ann, emptySet())

        assertThat(service.update(ann, board.id, card.id, CardChanges(labelIds = own)).labels)
            .containsExactlyInAnyOrder(bug, api)
        assertThat(service.update(ann, board.id, card.id, CardChanges(labelIds = emptySet())).labels)
            .isEqualTo(emptyList<Label>())
    }

    // tests.md: be-cards C25
    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `one unknown or foreign label rejects the whole set`(foreign: Boolean) {
        val board = fixture.board(ann)
        val bug = fixture.label(ann, "Bug")
        val missing = if (foreign) fixture.label(bob, "Bug").id else UUID.randomUUID()
        val card = fixture.card(fixture.column(board), "Fix login")
        val boardBefore = fixture.stored(board)
        val ids = setOf(bug.id, missing)
        oneMinuteLater()

        assertFailure { service.requireLabels(ann, ids) }.isInstanceOf<LabelNotFoundException>()
        assertFailure { service.update(ann, board.id, card.id, CardChanges(title = "X", labelIds = ids)) }
            .isInstanceOf<LabelNotFoundException>()

        assertThat(fixture.stored(card)).isEqualTo(card)
        assertThat(fixture.stored(board)).isEqualTo(boardBefore)
    }

    enum class Operation { GET, CREATE, UPDATE, MOVE, DELETE }

    private fun run(
        operation: Operation,
        ownerId: UUID,
        boardId: UUID,
        columnId: UUID,
        cardId: UUID,
    ) {
        when (operation) {
            Operation.GET -> service.get(ownerId, boardId, cardId)
            Operation.CREATE -> service.create(ownerId, boardId, columnId, "New")
            Operation.UPDATE -> service.update(ownerId, boardId, cardId, CardChanges(title = "New"))
            Operation.MOVE -> service.move(ownerId, boardId, cardId, columnId, BigInteger.ZERO)
            Operation.DELETE -> service.delete(ownerId, boardId, cardId)
        }
    }

    // tests.md: be-cards C26
    @ParameterizedTest
    @EnumSource
    fun `missing references have their exception and nothing is saved`(operation: Operation) {
        val first = fixture.board(ann, "AA")
        val firstColumn = fixture.column(first)
        val firstTarget = fixture.column(first)
        val firstCard = fixture.card(firstColumn, "A")
        val second = fixture.board(ann, "BB")
        val secondColumn = fixture.column(second)
        val secondCard = fixture.card(secondColumn, "B")
        val foreign = fixture.board(bob, "AA")
        val foreignColumn = fixture.column(foreign)
        val foreignCard = fixture.card(foreignColumn, "C")
        val cardsBefore = cards.all
        val boardsBefore = boards.all
        val saves = cards.saveCount to boards.saveCount
        oneMinuteLater()

        assertFailure { run(operation, bob, first.id, firstTarget.id, firstCard.id) }
            .isInstanceOf<BoardNotFoundException>()
        assertFailure { run(operation, ann, foreign.id, foreignColumn.id, foreignCard.id) }
            .isInstanceOf<BoardNotFoundException>()
        assertFailure { run(operation, ann, UUID.randomUUID(), firstTarget.id, firstCard.id) }
            .isInstanceOf<BoardNotFoundException>()
        if (operation == Operation.CREATE) {
            assertFailure { run(operation, ann, first.id, secondColumn.id, firstCard.id) }
                .isInstanceOf<ColumnNotFoundException>()
        } else {
            assertFailure { run(operation, ann, first.id, firstTarget.id, secondCard.id) }
                .isInstanceOf<CardNotFoundException>()
        }
        if (operation == Operation.MOVE) {
            assertFailure { run(operation, ann, first.id, secondColumn.id, firstCard.id) }
                .isInstanceOf<ColumnNotFoundException>()
        }

        assertThat(cards.all).isEqualTo(cardsBefore)
        assertThat(boards.all).isEqualTo(boardsBefore)
        assertThat(cards.saveCount to boards.saveCount).isEqualTo(saves)
    }

    // tests.md: be-cards C27
    @ParameterizedTest
    @ValueSource(ints = [0, 1, 2])
    fun `delete closes the gap in its column and moves only the board's time`(position: Int) {
        val board = fixture.board(ann)
        val column = fixture.column(board)
        val other = fixture.column(board)
        val before = listOf("A", "B", "C").map { fixture.card(column, it) }
        val otherBefore = listOf("D", "E", "F").map { fixture.card(other, it) }
        val boardBefore = fixture.stored(board)
        val later = oneMinuteLater()

        service.delete(ann, board.id, before[position].id)

        assertThat(cards.findAllByColumnId(column.id)).isEqualTo((before - before[position]).atTheirIndex())
        assertThat(cards.findAllByColumnId(other.id)).isEqualTo(otherBefore)
        assertThat(fixture.stored(board)).isEqualTo(boardBefore.copy(updatedAt = later))
    }

    private companion object {
        @JvmStatic
        fun movesWithinFourCards() = moves(sources = 0..3, targets = 0..3)

        @JvmStatic
        fun movesIntoThreeCards() = moves(sources = 0..2, targets = 0..3)

        private fun moves(
            sources: IntRange,
            targets: IntRange,
        ): List<Arguments> = sources.flatMap { from -> targets.map { to -> Arguments.of(from, to) } }
    }
}
