package com.plcoding.cardigan.board.service

import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.CardChanges
import com.plcoding.cardigan.board.domain.repository.BoardRepository
import com.plcoding.cardigan.board.domain.repository.CardRepository
import com.plcoding.cardigan.board.domain.repository.ColumnRepository
import com.plcoding.cardigan.board.domain.repository.LabelRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigInteger
import java.time.Clock
import java.util.UUID

/**
 * Cards of one board. Titles and descriptions arrive normalized. Every write locks the board's row
 * before it reads cards or columns, so card numbers stay unique and positions stay 0 to n-1.
 */
@Service
class CardService(
    private val boardRepository: BoardRepository,
    private val columnRepository: ColumnRepository,
    private val cardRepository: CardRepository,
    private val labelRepository: LabelRepository,
    private val clock: Clock,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(
        ownerId: UUID,
        boardId: UUID,
        cardId: UUID,
    ): Card = TODO()

    /** Throws `LabelNotFoundException` unless every ID names a label of the owner. */
    @Transactional(readOnly = true)
    fun requireLabels(
        ownerId: UUID,
        labelIds: Set<UUID>,
    ): Unit = TODO()

    /** Adds a card after the column's last one, with the board's next card number. */
    @Transactional
    fun create(
        ownerId: UUID,
        boardId: UUID,
        columnId: UUID,
        title: String,
    ): Card = TODO()

    /** Applies the sent fields. When nothing really differs, nothing changes, `updatedAt` included. */
    @Transactional
    fun update(
        ownerId: UUID,
        boardId: UUID,
        cardId: UUID,
        changes: CardChanges,
    ): Card = TODO()

    /**
     * Moves the card to [position], its final index in the column [columnId]. Returns the cards of
     * the source column, followed by those of the target column if it is another one, each in
     * position order. A move to the current place changes nothing.
     */
    @Transactional
    fun move(
        ownerId: UUID,
        boardId: UUID,
        cardId: UUID,
        columnId: UUID,
        position: BigInteger,
    ): List<Card> = TODO()

    @Transactional
    fun delete(
        ownerId: UUID,
        boardId: UUID,
        cardId: UUID,
    ): Unit = TODO()
}
