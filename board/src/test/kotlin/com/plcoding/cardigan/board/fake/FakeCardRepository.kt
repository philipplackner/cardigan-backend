package com.plcoding.cardigan.board.fake

import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.repository.CardRepository
import java.time.Instant
import java.util.UUID

class FakeCardRepository : CardRepository {
    private val cards = linkedMapOf<UUID, Card>()

    var saveCount = 0
        private set

    val all: List<Card> get() = cards.values.toList()

    override fun findByIdAndBoardId(
        id: UUID,
        boardId: UUID,
    ): Card? = cards[id]?.takeIf { it.boardId == boardId }

    override fun findAllByBoardId(boardId: UUID): List<Card> =
        cards.values
            .filter { it.boardId == boardId }
            .sortedBy { it.position }

    override fun findAllByColumnId(columnId: UUID): List<Card> =
        cards.values
            .filter { it.columnId == columnId }
            .sortedBy { it.position }

    override fun countByColumnId(columnId: UUID): Int = cards.values.count { it.columnId == columnId }

    override fun countByBoardIds(boardIds: Collection<UUID>): Map<UUID, Int> =
        cards.values
            .filter { it.boardId in boardIds }
            .groupingBy { it.boardId }
            .eachCount()

    override fun save(card: Card): Card {
        saveCount++
        cards[card.id] = card
        return card
    }

    override fun insertAll(cards: List<Card>) {
        cards.forEach { card ->
            check(card.id !in this.cards) { "Card ${card.id} is already stored" }
            this.cards[card.id] = card
        }
    }

    override fun delete(id: UUID) {
        cards.remove(id)
    }

    override fun shiftPositions(
        columnId: UUID,
        first: Int,
        last: Int,
        delta: Int,
    ) {
        cards.replaceAll { _, card ->
            if (card.columnId == columnId && card.position in first..last) {
                card.copy(position = card.position + delta)
            } else {
                card
            }
        }
    }

    override fun closeGapAfter(
        columnId: UUID,
        position: Int,
    ) {
        shiftPositions(columnId, position + 1, Int.MAX_VALUE, -1)
    }

    override fun findBoardIdsByLabelId(labelId: UUID): Set<UUID> =
        cards.values
            .filter { it.carries(labelId) }
            .map { it.boardId }
            .toSet()

    override fun detachLabel(
        labelId: UUID,
        now: Instant,
    ) {
        cards.replaceAll { _, card ->
            if (card.carries(labelId)) {
                card.copy(labels = card.labels.filterNot { it.id == labelId }, updatedAt = now)
            } else {
                card
            }
        }
    }

    fun deleteAllOfBoard(boardId: UUID) {
        cards.values.removeIf { it.boardId == boardId }
    }

    fun deleteAllOfColumn(columnId: UUID) {
        cards.values.removeIf { it.columnId == columnId }
    }

    private fun Card.carries(labelId: UUID): Boolean = labels.any { it.id == labelId }
}
