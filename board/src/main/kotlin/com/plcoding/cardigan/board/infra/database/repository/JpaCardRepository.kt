package com.plcoding.cardigan.board.infra.database.repository

import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.repository.CardRepository
import com.plcoding.cardigan.board.infra.database.entity.BoardEntity
import com.plcoding.cardigan.board.infra.database.entity.CardEntity
import com.plcoding.cardigan.board.infra.database.entity.CardLabelEntity
import com.plcoding.cardigan.board.infra.database.entity.ColumnEntity
import com.plcoding.cardigan.board.infra.database.entity.LabelEntity
import com.plcoding.cardigan.board.infra.database.mapper.toCard
import com.plcoding.cardigan.board.infra.database.mapper.toCardEntity
import com.plcoding.cardigan.board.infra.database.mapper.toLabel
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** Loads cards with one query and their labels with a second one, however many cards there are. */
@Repository
class JpaCardRepository(
    private val springDataCardRepository: SpringDataCardRepository,
    private val springDataCardLabelRepository: SpringDataCardLabelRepository,
    private val entityManager: EntityManager,
) : CardRepository {
    override fun findByIdAndBoardId(
        id: UUID,
        boardId: UUID,
    ): Card? {
        val card = springDataCardRepository.findByIdAndBoardId(id, boardId) ?: return null
        return card.toCard(springDataCardLabelRepository.findAllByCardId(id).map { it.label.toLabel() })
    }

    override fun findAllByBoardId(boardId: UUID): List<Card> =
        withLabels(
            springDataCardRepository.findAllByBoardIdOrderByPositionAsc(boardId),
            springDataCardLabelRepository.findAllByBoardId(boardId),
        )

    override fun findAllByColumnId(columnId: UUID): List<Card> =
        withLabels(
            springDataCardRepository.findAllByColumnIdOrderByPositionAsc(columnId),
            springDataCardLabelRepository.findAllByColumnId(columnId),
        )

    override fun countByColumnId(columnId: UUID): Int =
        Math.toIntExact(springDataCardRepository.countByColumnId(columnId))

    override fun countByBoardIds(boardIds: Collection<UUID>): Map<UUID, Int> {
        if (boardIds.isEmpty()) return emptyMap()
        return springDataCardRepository
            .countByBoardIds(boardIds)
            .associate { it.boardId to Math.toIntExact(it.cardCount) }
    }

    override fun save(card: Card): Card {
        val board = entityManager.getReference(BoardEntity::class.java, card.boardId)
        val column = entityManager.getReference(ColumnEntity::class.java, card.columnId)
        val saved = springDataCardRepository.save(card.toCardEntity(board, column)).toCard(card.labels)
        saveLabels(card)
        return saved
    }

    private fun saveLabels(card: Card) {
        val stored = springDataCardLabelRepository.findLabelIdsByCardId(card.id)
        val wanted =
            card.labels
                .map { it.id }
                .toSet()
        val removed = stored - wanted
        if (removed.isNotEmpty()) springDataCardLabelRepository.detachFromCard(card.id, removed)
        (wanted - stored).forEach { labelId -> persistCardLabel(card.id, labelId) }
    }

    private fun persistCardLabel(
        cardId: UUID,
        labelId: UUID,
    ) {
        entityManager.persist(
            CardLabelEntity(
                card = entityManager.getReference(CardEntity::class.java, cardId),
                label = entityManager.getReference(LabelEntity::class.java, labelId),
            ),
        )
    }

    override fun insertAll(cards: List<Card>) {
        cards.chunked(INSERT_CHUNK_SIZE).forEach { chunk ->
            // Cards first, then labels: alternating between the two tables would end a JDBC batch each time.
            chunk.forEach { card ->
                val board = entityManager.getReference(BoardEntity::class.java, card.boardId)
                val column = entityManager.getReference(ColumnEntity::class.java, card.columnId)
                entityManager.persist(card.toCardEntity(board, column))
            }
            chunk.forEach { card -> card.labels.forEach { label -> persistCardLabel(card.id, label.id) } }
            // Keeps the memory use flat, however many cards there are.
            entityManager.flush()
            entityManager.clear()
        }
    }

    override fun delete(id: UUID) {
        springDataCardRepository.deleteCard(id)
    }

    override fun shiftPositions(
        columnId: UUID,
        first: Int,
        last: Int,
        delta: Int,
    ) {
        springDataCardRepository.shiftPositions(columnId, first, last, delta)
    }

    override fun closeGapAfter(
        columnId: UUID,
        position: Int,
    ) {
        springDataCardRepository.closeGapAfter(columnId, position)
    }

    override fun findBoardIdsByLabelId(labelId: UUID): Set<UUID> =
        springDataCardLabelRepository.findBoardIdsByLabelId(labelId)

    override fun detachLabel(
        labelId: UUID,
        now: Instant,
    ) {
        // The cards are found through their label, so the label can only be removed afterwards.
        springDataCardRepository.touchAllWithLabel(labelId, now)
        springDataCardLabelRepository.detachFromAllCards(labelId)
    }

    private fun withLabels(
        cards: List<CardEntity>,
        cardLabels: List<CardLabelEntity>,
    ): List<Card> {
        val labelsByCard = cardLabels.groupBy({ it.card.id }, { it.label.toLabel() })
        return cards.map { it.toCard(labelsByCard[it.id].orEmpty()) }
    }

    private companion object {
        const val INSERT_CHUNK_SIZE = 1_000
    }
}
