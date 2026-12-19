package com.plcoding.cardigan.board.domain.model

import java.time.Instant
import java.util.UUID

const val BOARD_NAME_MAX_LENGTH = 100

/**
 * A board. [ownerId] is the ID of the user who created it; [key] is uppercase and never changes.
 * [lastCardNumber] is the highest card number ever assigned in the board, 0 before the first card.
 */
data class Board(
    val id: UUID,
    val ownerId: UUID,
    val name: String,
    val key: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val lastCardNumber: Int = 0,
) {
    init {
        require(checkBoardKey(key) == null) { "Board key must be 2 to 5 letters A to Z" }
        require(lastCardNumber >= 0) { "Last card number must not be negative" }
    }
}

/** A board together with all its columns in position order and the cards of all columns. */
data class BoardWithColumns(
    val board: Board,
    val columns: List<Column>,
    val cards: List<Card>,
)

/** A board as an entry of the board list, with the number of cards in all its columns. */
data class BoardSummary(
    val board: Board,
    val cardCount: Int,
)
