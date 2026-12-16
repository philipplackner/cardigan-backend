package com.plcoding.cardigan.board.infra.database.repository

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import com.plcoding.cardigan.board.domain.model.Board
import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.Column
import org.hibernate.SessionFactory
import org.hibernate.exception.ConstraintViolationException
import org.junit.jupiter.api.Test
import java.util.UUID

class JpaCardRepositoryTest : CardPersistenceTest() {
    private val later = now.plusSeconds(60)

    private fun nativeStrings(sql: String): List<String> =
        entityManager.entityManager
            .createNativeQuery(sql)
            .resultList
            .map { it as String }

    private fun storedCardIds(): List<String> = nativeStrings("SELECT CAST(id AS text) FROM board_service.cards")

    private fun storedAttachments(): List<String> =
        nativeStrings("SELECT concat(card_id, ' ', label_id) FROM board_service.card_labels")

    private fun storedLabelIds(): List<String> = nativeStrings("SELECT CAST(id AS text) FROM board_service.labels")

    private fun Card.attachments(): List<String> = labels.map { "$id ${it.id}" }

    private fun nativeInsertCard(
        boardId: UUID,
        columnId: UUID,
        number: Int,
        position: Int,
    ): Int =
        entityManager.entityManager
            .createNativeQuery(
                """
                INSERT INTO board_service.cards
                    (id, board_id, column_id, number, title, description, position, created_at, updated_at)
                VALUES (?1, ?2, ?3, ?4, 'Native', '', ?5, now(), now())
                """,
            ).setParameter(1, UUID.randomUUID())
            .setParameter(2, boardId)
            .setParameter(3, columnId)
            .setParameter(4, number)
            .setParameter(5, position)
            .executeUpdate()

    private fun nativeDelete(
        table: String,
        id: UUID,
    ) {
        entityManager.entityManager
            .createNativeQuery("DELETE FROM board_service.$table WHERE id = ?1")
            .setParameter(1, id)
            .executeUpdate()
    }

    // tests.md: be-cards C30
    @Test
    fun `saved card reads back equal at the text and number limits, and only under its board`() {
        val board = savedBoard("AA")
        val other = savedBoard("BB")
        val column = savedColumn(board)
        val big =
            card(
                column,
                0,
                savedLabel("Bug"),
                savedLabel("api"),
                number = 1_000_000_000,
                title = "😀".repeat(200),
                description = "😀".repeat(10_000),
                updatedAt = later,
            )
        val plain = card(column, 1, number = 1, description = "")
        cards.save(big)
        cards.save(plain)
        flushAndClear()

        assertThat(stored(big)).isEqualTo(big.comparable())
        assertThat(stored(plain)).isEqualTo(plain)
        assertThat(cards.findByIdAndBoardId(big.id, other.id)).isNull()
    }

    // tests.md: be-cards C31
    @Test
    fun `cards of a board and of a column come in position order with exactly their labels`() {
        val board = savedBoard("AA")
        val x = savedColumn(board, 0)
        val y = savedColumn(board, 1)
        val empty = savedColumn(board, 2)
        val bug = savedLabel("Bug")
        val api = savedLabel("api")
        val docs = savedLabel("docs")
        val x2 = savedCard(x, 2, bug, api)
        val y1 = savedCard(y, 1, bug)
        val x0 = savedCard(x, 0)
        val y2 = savedCard(y, 2)
        val x1 = savedCard(x, 1, docs)
        val y0 = savedCard(y, 0, api, docs)
        savedCard(savedColumn(savedBoard("BB")), 0, bug)
        flushAndClear()

        val ofBoard = cards.findAllByBoardId(board.id).comparable()

        assertThat(ofBoard.size).isEqualTo(6)
        assertThat(ofBoard.filter { it.columnId == x.id }).isEqualTo(listOf(x0, x1, x2).comparable())
        assertThat(ofBoard.filter { it.columnId == y.id }).isEqualTo(listOf(y0, y1, y2).comparable())
        assertThat(cards.findAllByColumnId(x.id).comparable()).isEqualTo(listOf(x0, x1, x2).comparable())
        assertThat(cards.findAllByColumnId(y.id).comparable()).isEqualTo(listOf(y0, y1, y2).comparable())
        assertThat(cards.findAllByColumnId(empty.id)).isEmpty()
    }

    // tests.md: be-cards C32
    @Test
    fun `loading the cards of a board with their labels takes two queries, however many there are`() {
        val attached = listOf("Bug", "api", "docs").map { savedLabel(it) }.toTypedArray()
        val small = savedBoard("AA")
        val large = savedBoard("BB")
        val smallColumn = savedColumn(small)
        val largeColumn = savedColumn(large)
        repeat(2) { savedCard(smallColumn, it, *attached) }
        repeat(20) { savedCard(largeColumn, it, *attached) }
        flushAndClear()

        assertThat(statementsToLoad(small, cardCount = 2)).isEqualTo(2L)
        assertThat(statementsToLoad(large, cardCount = 20)).isEqualTo(2L)
    }

    private fun statementsToLoad(
        board: Board,
        cardCount: Int,
    ): Long {
        entityManager.clear()
        val statistics =
            entityManager.entityManager.entityManagerFactory
                .unwrap(SessionFactory::class.java)
                .statistics
        statistics.isStatisticsEnabled = true
        try {
            statistics.clear()
            val loaded = cards.findAllByBoardId(board.id)
            assertThat(loaded.flatMap { card -> card.labels.map { it.name } }.size).isEqualTo(cardCount * 3)
            return statistics.prepareStatementCount
        } finally {
            statistics.isStatisticsEnabled = false
        }
    }

    // tests.md: be-cards C33
    @Test
    fun `cards are counted per column and per requested board`() {
        val first = savedBoard("AA")
        val second = savedBoard("BB")
        val third = savedBoard("CC")
        val x = savedColumn(first, 0)
        val y = savedColumn(first, 1)
        val z = savedColumn(first, 2)
        savedCard(x, 0)
        savedCard(x, 1)
        savedCard(y, 0)
        savedCard(savedColumn(third), 0)
        flushAndClear()

        assertThat(listOf(x, y, z).map { cards.countByColumnId(it.id) }).containsExactly(2, 1, 0)
        assertThat(cards.countByBoardIds(listOf(first.id, second.id))).isEqualTo(mapOf(first.id to 3))
        assertThat(cards.countByBoardIds(emptyList())).isEqualTo(emptyMap())
    }

    // tests.md: be-cards C34
    @Test
    fun `saving a stored card again changes everything but its number and creation time`() {
        val board = savedBoard()
        val x = savedColumn(board, 0)
        val y = savedColumn(board, 1)
        val one = savedLabel("one")
        val two = savedLabel("two")
        val three = savedLabel("three")
        val card = savedCard(x, 0, one, two)
        val other = savedCard(x, 1, one)
        flushAndClear()

        val changed =
            card.copy(
                columnId = y.id,
                title = "Fix logout",
                description = "New",
                labels = listOf(two, three),
                position = 4,
                updatedAt = later,
            )
        cards.save(changed.copy(number = 99, createdAt = later))
        flushAndClear()

        assertThat(stored(card)).isEqualTo(changed.comparable())
        assertThat(stored(other)).isEqualTo(other)
    }

    private fun savedCardsAt(
        column: Column,
        vararg positions: Int,
    ): List<Card> = positions.map { savedCard(column, it) }

    private fun assertShifted(
        delta: Int,
        expectedPositions: List<Int>,
    ) {
        val board = savedBoard()
        val shifted = savedCardsAt(savedColumn(board, 0), 0, 1, 2, 3, 4)
        val others = savedCardsAt(savedColumn(board, 1), 0, 1, 2, 3, 4)
        flushAndClear()

        cards.shiftPositions(shifted[0].columnId, first = 1, last = 3, delta = delta)

        val expected = shifted.zip(expectedPositions) { card, position -> card.copy(position = position) }
        assertThat(shifted.map { stored(it) }).isEqualTo(expected)
        assertThat(others.map { stored(it) }).isEqualTo(others)
    }

    // tests.md: be-cards C35
    @Test
    fun `shift up moves exactly the closed range of its column and keeps updatedAt`() {
        assertShifted(delta = 1, expectedPositions = listOf(0, 2, 3, 4, 4))
    }

    // tests.md: be-cards C35
    @Test
    fun `shift down moves exactly the closed range of its column and keeps updatedAt`() {
        assertShifted(delta = -1, expectedPositions = listOf(0, 0, 1, 2, 4))
    }

    // tests.md: be-cards C36
    @Test
    fun `closing a gap moves only the cards after it in its column and keeps updatedAt`() {
        val board = savedBoard()
        val gapped = savedCardsAt(savedColumn(board, 0), 0, 1, 3, 4)
        val others = savedCardsAt(savedColumn(board, 1), 0, 1, 2, 3, 4)
        flushAndClear()

        cards.closeGapAfter(gapped[0].columnId, position = 2)

        assertThat(gapped.map { stored(it) })
            .isEqualTo(gapped.mapIndexed { index, card -> card.copy(position = index) })
        assertThat(others.map { stored(it) }).isEqualTo(others)
    }

    // tests.md: be-cards C37
    @Test
    fun `bulk changes see pending saves and later reads see the bulk changes`() {
        val column = savedColumn(savedBoard())
        val bug = savedLabel("Bug")
        val saved = listOf(savedCard(column, 0, bug), savedCard(column, 1, bug))
        assertThat(saved.map { stored(it) }).isEqualTo(saved)

        cards.shiftPositions(column.id, first = 0, last = 1, delta = 1)

        assertThat(saved.map { stored(it) }).isEqualTo(saved.map { it.copy(position = it.position + 1) })

        cards.detachLabel(bug.id, later)

        assertThat(saved.map { stored(it) }).isEqualTo(
            saved.map { it.copy(position = it.position + 1, labels = emptyList(), updatedAt = later) },
        )
    }

    // tests.md: be-cards C38
    @Test
    fun `boards of a label are those with a card that carries it`() {
        val first = savedBoard("AA")
        val second = savedBoard("BB")
        val third = savedBoard("CC")
        val one = savedLabel("one")
        val two = savedLabel("two")
        val unused = savedLabel("unused")
        val firstColumn = savedColumn(first)
        savedCard(firstColumn, 0, one)
        savedCard(firstColumn, 1, one)
        savedCard(savedColumn(second), 0, one)
        savedCard(savedColumn(third), 0, two)
        flushAndClear()

        assertThat(cards.findBoardIdsByLabelId(one.id)).isEqualTo(setOf(first.id, second.id))
        assertThat(cards.findBoardIdsByLabelId(two.id)).isEqualTo(setOf(third.id))
        assertThat(cards.findBoardIdsByLabelId(unused.id)).isEmpty()
    }

    // tests.md: be-cards C39
    @Test
    fun `detaching a label changes only the cards that carry it and keeps the label`() {
        val column = savedColumn(savedBoard("AA"))
        val one = savedLabel("one")
        val two = savedLabel("two")
        val both = savedCard(column, 0, one, two)
        val onlyTwo = savedCard(column, 1, two)
        val elsewhere = savedCard(savedColumn(savedBoard("BB")), 0, one)
        flushAndClear()

        cards.detachLabel(one.id, later)
        flushAndClear()

        assertThat(stored(both)).isEqualTo(both.copy(labels = listOf(two), updatedAt = later))
        assertThat(stored(onlyTwo)).isEqualTo(onlyTwo)
        assertThat(stored(elsewhere)).isEqualTo(elsewhere.copy(labels = emptyList(), updatedAt = later))
        assertThat(labels.findByIdAndOwnerId(one.id, owner)).isNotNull()
    }

    // tests.md: be-cards C40
    @Test
    fun `database rejects a used number in another column of the board`() {
        val board = savedBoard()
        val card = savedCard(savedColumn(board, 0), 0)
        val other = savedColumn(board, 1)
        flushAndClear()

        assertFailure { nativeInsertCard(board.id, other.id, number = card.number, position = 0) }
            .isInstanceOf<ConstraintViolationException>()
    }

    // tests.md: be-cards C40
    @Test
    fun `database accepts a used number on another board`() {
        val card = savedCard(savedColumn(savedBoard("AA")), 0)
        val other = savedBoard("BB")
        val column = savedColumn(other)
        flushAndClear()

        assertThat(nativeInsertCard(other.id, column.id, number = card.number, position = 0)).isEqualTo(1)
    }

    // tests.md: be-cards C40
    @Test
    fun `database rejects the same label on a card twice`() {
        val bug = savedLabel("Bug")
        val card = savedCard(savedColumn(savedBoard()), 0, bug)
        flushAndClear()
        val insert =
            entityManager.entityManager
                .createNativeQuery("INSERT INTO board_service.card_labels (card_id, label_id) VALUES (?1, ?2)")
                .setParameter(1, card.id)
                .setParameter(2, bug.id)

        assertFailure { insert.executeUpdate() }.isInstanceOf<ConstraintViolationException>()
    }

    // tests.md: be-cards C41
    @Test
    fun `database rejects the number 0`() {
        val board = savedBoard()
        val column = savedColumn(board)
        flushAndClear()

        assertFailure { nativeInsertCard(board.id, column.id, number = 0, position = 0) }
            .isInstanceOf<ConstraintViolationException>()
    }

    // tests.md: be-cards C41
    @Test
    fun `database rejects the position -1`() {
        val board = savedBoard()
        val column = savedColumn(board)
        flushAndClear()

        assertFailure { nativeInsertCard(board.id, column.id, number = 1, position = -1) }
            .isInstanceOf<ConstraintViolationException>()
    }

    // tests.md: be-cards C41
    @Test
    fun `database accepts the number 1 at position 0`() {
        val board = savedBoard()
        val column = savedColumn(board)
        flushAndClear()

        assertThat(nativeInsertCard(board.id, column.id, number = 1, position = 0)).isEqualTo(1)
    }

    /** Two boards with two columns each and one card with both labels per column. */
    private inner class LabeledBoards {
        val bug = savedLabel("Bug")
        val docs = savedLabel("docs")
        val first = savedBoard("AA")
        val second = savedBoard("BB")
        val firstColumns = listOf(savedColumn(first, 0), savedColumn(first, 1))
        val firstCards = firstColumns.map { savedCard(it, 0, bug, docs) }
        val secondCards = listOf(0, 1).map { savedCard(savedColumn(second, it), 0, bug, docs) }

        init {
            flushAndClear()
        }

        fun assertLeft(vararg left: Card) {
            assertThat(storedCardIds()).containsExactlyInAnyOrder(*left.map { it.id.toString() }.toTypedArray())
            assertThat(storedAttachments())
                .containsExactlyInAnyOrder(*left.flatMap { it.attachments() }.toTypedArray())
            assertThat(storedLabelIds()).containsExactlyInAnyOrder(bug.id.toString(), docs.id.toString())
        }
    }

    // tests.md: be-cards C42
    @Test
    fun `deleting a column row removes its cards and their attachments only`() {
        val stored = LabeledBoards()

        nativeDelete("columns", stored.firstColumns[0].id)

        stored.assertLeft(stored.firstCards[1], *stored.secondCards.toTypedArray())
    }

    // tests.md: be-cards C42
    @Test
    fun `deleting a board row removes its cards and their attachments only`() {
        val stored = LabeledBoards()

        nativeDelete("boards", stored.first.id)

        stored.assertLeft(*stored.secondCards.toTypedArray())
    }

    // tests.md: be-cards C42
    @Test
    fun `deleting a label row removes its attachments and no card`() {
        val stored = LabeledBoards()
        val all = stored.firstCards + stored.secondCards

        nativeDelete("labels", stored.bug.id)

        assertThat(storedCardIds()).containsExactlyInAnyOrder(*all.map { it.id.toString() }.toTypedArray())
        assertThat(storedAttachments())
            .containsExactlyInAnyOrder(*all.map { "${it.id} ${stored.docs.id}" }.toTypedArray())
        assertThat(storedLabelIds()).containsExactly(
            stored.docs.id
                .toString(),
        )
    }
}
