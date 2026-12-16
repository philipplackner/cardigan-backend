package com.plcoding.cardigan.board.infra.database.repository

import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.repository.CardRepository
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

@Repository
class JpaCardRepository : CardRepository {
    override fun findByIdAndBoardId(
        id: UUID,
        boardId: UUID,
    ): Card? = TODO()

    override fun findAllByBoardId(boardId: UUID): List<Card> = TODO()

    override fun findAllByColumnId(columnId: UUID): List<Card> = TODO()

    override fun countByColumnId(columnId: UUID): Int = TODO()

    override fun countByBoardIds(boardIds: Collection<UUID>): Map<UUID, Int> = TODO()

    override fun save(card: Card): Card = TODO()

    override fun delete(id: UUID): Unit = TODO()

    override fun shiftPositions(
        columnId: UUID,
        first: Int,
        last: Int,
        delta: Int,
    ): Unit = TODO()

    override fun closeGapAfter(
        columnId: UUID,
        position: Int,
    ): Unit = TODO()

    override fun findBoardIdsByLabelId(labelId: UUID): Set<UUID> = TODO()

    override fun detachLabel(
        labelId: UUID,
        now: Instant,
    ): Unit = TODO()
}
