package com.plcoding.cardigan.board.infra.database.repository

import com.plcoding.cardigan.board.infra.database.entity.CardEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant
import java.util.UUID

interface SpringDataCardRepository : JpaRepository<CardEntity, UUID> {
    fun findByIdAndBoardId(
        id: UUID,
        boardId: UUID,
    ): CardEntity?

    fun findAllByBoardIdOrderByPositionAsc(boardId: UUID): List<CardEntity>

    fun findAllByColumnIdOrderByPositionAsc(columnId: UUID): List<CardEntity>

    fun countByColumnId(columnId: UUID): Long

    @Query(
        """
        SELECT c.board.id AS boardId, COUNT(c) AS cardCount
        FROM CardEntity c
        WHERE c.board.id IN :boardIds
        GROUP BY c.board.id
        """,
    )
    fun countByBoardIds(boardIds: Collection<UUID>): List<BoardCardCount>

    // A bulk delete, because the labels of the card may be loaded and the database removes them.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM CardEntity c WHERE c.id = :id")
    fun deleteCard(id: UUID): Int

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
        """
        UPDATE CardEntity c
        SET c.position = c.position + :delta
        WHERE c.column.id = :columnId
        AND c.position BETWEEN :first AND :last
        """,
    )
    fun shiftPositions(
        columnId: UUID,
        first: Int,
        last: Int,
        delta: Int,
    ): Int

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
        """
        UPDATE CardEntity c
        SET c.position = c.position - 1
        WHERE c.column.id = :columnId
        AND c.position > :position
        """,
    )
    fun closeGapAfter(
        columnId: UUID,
        position: Int,
    ): Int

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
        """
        UPDATE CardEntity c
        SET c.updatedAt = :now
        WHERE c.id IN (SELECT cl.card.id FROM CardLabelEntity cl WHERE cl.label.id = :labelId)
        """,
    )
    fun touchAllWithLabel(
        labelId: UUID,
        now: Instant,
    ): Int
}

interface BoardCardCount {
    val boardId: UUID
    val cardCount: Long
}
