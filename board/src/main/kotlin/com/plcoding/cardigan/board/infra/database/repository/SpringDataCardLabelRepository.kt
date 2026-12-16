package com.plcoding.cardigan.board.infra.database.repository

import com.plcoding.cardigan.board.infra.database.entity.CardLabelEntity
import com.plcoding.cardigan.board.infra.database.entity.CardLabelId
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.util.UUID

/** The `findAll` queries load the labels along, so reading them takes no further query. */
interface SpringDataCardLabelRepository : JpaRepository<CardLabelEntity, CardLabelId> {
    @Query("SELECT cl FROM CardLabelEntity cl JOIN FETCH cl.label WHERE cl.card.id = :cardId")
    fun findAllByCardId(cardId: UUID): List<CardLabelEntity>

    @Query("SELECT cl FROM CardLabelEntity cl JOIN FETCH cl.label WHERE cl.card.column.id = :columnId")
    fun findAllByColumnId(columnId: UUID): List<CardLabelEntity>

    @Query("SELECT cl FROM CardLabelEntity cl JOIN FETCH cl.label WHERE cl.card.board.id = :boardId")
    fun findAllByBoardId(boardId: UUID): List<CardLabelEntity>

    @Query("SELECT cl.label.id FROM CardLabelEntity cl WHERE cl.card.id = :cardId")
    fun findLabelIdsByCardId(cardId: UUID): Set<UUID>

    @Query("SELECT DISTINCT cl.card.board.id FROM CardLabelEntity cl WHERE cl.label.id = :labelId")
    fun findBoardIdsByLabelId(labelId: UUID): Set<UUID>

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM CardLabelEntity cl WHERE cl.card.id = :cardId AND cl.label.id IN :labelIds")
    fun detachFromCard(
        cardId: UUID,
        labelIds: Set<UUID>,
    ): Int

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM CardLabelEntity cl WHERE cl.label.id = :labelId")
    fun detachFromAllCards(labelId: UUID): Int
}
