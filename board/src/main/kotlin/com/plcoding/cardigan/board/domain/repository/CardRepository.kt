package com.plcoding.cardigan.board.domain.repository

import com.plcoding.cardigan.board.domain.model.Card
import java.time.Instant
import java.util.UUID

/** A lookup by ID takes the board, so a card under the wrong board looks exactly like a missing one. */
interface CardRepository {
    fun findByIdAndBoardId(
        id: UUID,
        boardId: UUID,
    ): Card?

    /** The cards of all columns of the board, in ascending position order within a column. */
    fun findAllByBoardId(boardId: UUID): List<Card>

    /** The column's cards in ascending position order. */
    fun findAllByColumnId(columnId: UUID): List<Card>

    fun countByColumnId(columnId: UUID): Int

    /** The number of cards per board. Boards without cards are missing from the map. */
    fun countByBoardIds(boardIds: Collection<UUID>): Map<UUID, Int>

    /** Inserts or updates the card, including its label set. */
    fun save(card: Card): Card

    /** Inserts the cards with their label sets. They must all be new. Does nothing for an empty list. */
    fun insertAll(cards: List<Card>): Unit = TODO()

    fun delete(id: UUID)

    /**
     * Adds [delta] to the position of every card of the column from [first] to [last], both
     * included. `updatedAt` of the shifted cards stays as it is.
     */
    fun shiftPositions(
        columnId: UUID,
        first: Int,
        last: Int,
        delta: Int,
    )

    /** Moves every card of the column after [position] one position down, keeping `updatedAt`. */
    fun closeGapAfter(
        columnId: UUID,
        position: Int,
    )

    /** The boards with at least one card that carries the label. */
    fun findBoardIdsByLabelId(labelId: UUID): Set<UUID>

    /** Removes the label from every card that carries it and sets `updatedAt` of those cards to [now]. */
    fun detachLabel(
        labelId: UUID,
        now: Instant,
    )
}
