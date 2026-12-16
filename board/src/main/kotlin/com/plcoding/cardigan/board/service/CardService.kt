package com.plcoding.cardigan.board.service

import com.plcoding.cardigan.board.domain.exception.BoardNotFoundException
import com.plcoding.cardigan.board.domain.exception.CardNotFoundException
import com.plcoding.cardigan.board.domain.exception.ColumnNotFoundException
import com.plcoding.cardigan.board.domain.exception.LabelNotFoundException
import com.plcoding.cardigan.board.domain.model.Board
import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.CardChanges
import com.plcoding.cardigan.board.domain.model.Column
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.model.requireInRange
import com.plcoding.cardigan.board.domain.model.shiftForMove
import com.plcoding.cardigan.board.domain.repository.BoardRepository
import com.plcoding.cardigan.board.domain.repository.CardRepository
import com.plcoding.cardigan.board.domain.repository.ColumnRepository
import com.plcoding.cardigan.board.domain.repository.LabelRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigInteger
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Cards of one board. Titles and descriptions arrive normalized. Every write locks the board's row
 * before it reads cards or columns, so card numbers stay unique and positions stay 0 to n-1.
 * Labels are locked before the board, as in [LabelService.delete], so the two can't deadlock.
 */
@Service
class CardService(
    private val boardRepository: BoardRepository,
    private val columnRepository: ColumnRepository,
    private val cardRepository: CardRepository,
    private val labelRepository: LabelRepository,
    private val clock: Clock,
) {
    // One snapshot for both reads, so a card deleted in between never comes back without labels.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(
        ownerId: UUID,
        boardId: UUID,
        cardId: UUID,
    ): Card {
        boardRepository.findByIdAndOwnerId(boardId, ownerId) ?: throw BoardNotFoundException(boardId)
        return cardIn(boardId, cardId)
    }

    /** Throws `LabelNotFoundException` unless every ID names a label of the owner. */
    @Transactional(readOnly = true)
    fun requireLabels(
        ownerId: UUID,
        labelIds: Set<UUID>,
    ) {
        requireAllFound(labelIds, labelRepository.findAllByIdsAndOwnerId(labelIds, ownerId))
    }

    /** Adds a card after the column's last one, with the board's next card number. */
    @Transactional
    fun create(
        ownerId: UUID,
        boardId: UUID,
        columnId: UUID,
        title: String,
    ): Card {
        val board = lockBoard(ownerId, boardId)
        val now = clock.instant()
        val column = columnIn(boardId, columnId)
        val number = board.lastCardNumber + 1
        val card =
            cardRepository.save(
                Card(
                    id = UUID.randomUUID(),
                    boardId = boardId,
                    columnId = column.id,
                    number = number,
                    title = title,
                    description = "",
                    labels = emptyList(),
                    position = cardRepository.countByColumnId(column.id),
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        boardRepository.save(board.copy(lastCardNumber = number, updatedAt = now))
        return card
    }

    /** Applies the sent fields. When nothing really differs, nothing changes, `updatedAt` included. */
    @Transactional
    fun update(
        ownerId: UUID,
        boardId: UUID,
        cardId: UUID,
        changes: CardChanges,
    ): Card {
        val labels = changes.labelIds?.let { lockLabels(ownerId, it) }
        val board = lockBoard(ownerId, boardId)
        val now = clock.instant()
        val stored = cardIn(boardId, cardId)
        val changed =
            stored.copy(
                title = changes.title ?: stored.title,
                description = changes.description ?: stored.description,
                labels = labels ?: stored.labels,
            )
        if (changed.hasSameContentAs(stored)) return stored
        val updated = cardRepository.save(changed.copy(updatedAt = now))
        touch(board, now)
        return updated
    }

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
    ): List<Card> {
        val board = lockBoard(ownerId, boardId)
        val now = clock.instant()
        val card = cardIn(boardId, cardId)
        val target = columnIn(boardId, columnId)
        if (target.id != card.columnId) {
            moveToColumn(card, target.id, position, now)
            touch(board, now)
            return cardRepository.findAllByColumnId(card.columnId) + cardRepository.findAllByColumnId(target.id)
        }
        if (moveWithinColumn(card, position)) touch(board, now)
        return cardRepository.findAllByColumnId(target.id)
    }

    @Transactional
    fun delete(
        ownerId: UUID,
        boardId: UUID,
        cardId: UUID,
    ) {
        val board = lockBoard(ownerId, boardId)
        val now = clock.instant()
        val card = cardIn(boardId, cardId)
        cardRepository.delete(card.id)
        cardRepository.closeGapAfter(card.columnId, card.position)
        touch(board, now)
    }

    // Returns false when the card is already at the position. The move keeps the card's `updatedAt`.
    private fun moveWithinColumn(
        card: Card,
        position: BigInteger,
    ): Boolean {
        val target = requireInRange(POSITION_FIELD, position, cardRepository.countByColumnId(card.columnId))
        if (target == card.position) return false
        val shift = shiftForMove(from = card.position, to = target)
        cardRepository.shiftPositions(card.columnId, shift.first, shift.last, shift.delta)
        cardRepository.save(card.copy(position = target))
        return true
    }

    private fun moveToColumn(
        card: Card,
        columnId: UUID,
        position: BigInteger,
        now: Instant,
    ) {
        val count = cardRepository.countByColumnId(columnId)
        val target = requireInRange(POSITION_FIELD, position, count + 1)
        cardRepository.closeGapAfter(card.columnId, card.position)
        cardRepository.shiftPositions(columnId, first = target, last = count - 1, delta = 1)
        cardRepository.save(card.copy(columnId = columnId, position = target, updatedAt = now))
    }

    private fun Card.hasSameContentAs(other: Card): Boolean =
        title == other.title && description == other.description && labelIds() == other.labelIds()

    private fun Card.labelIds(): Set<UUID> = labels.map { it.id }.toSet()

    private fun lockLabels(
        ownerId: UUID,
        labelIds: Set<UUID>,
    ): List<Label> = labelRepository.lockAllByIdsAndOwnerId(labelIds, ownerId).also { requireAllFound(labelIds, it) }

    private fun requireAllFound(
        labelIds: Set<UUID>,
        found: List<Label>,
    ) {
        val missing = labelIds - found.map { it.id }.toSet()
        if (missing.isNotEmpty()) throw LabelNotFoundException(missing.first())
    }

    private fun lockBoard(
        ownerId: UUID,
        boardId: UUID,
    ): Board = boardRepository.lockByIdAndOwner(boardId, ownerId) ?: throw BoardNotFoundException(boardId)

    private fun cardIn(
        boardId: UUID,
        cardId: UUID,
    ): Card = cardRepository.findByIdAndBoardId(cardId, boardId) ?: throw CardNotFoundException(cardId)

    private fun columnIn(
        boardId: UUID,
        columnId: UUID,
    ): Column = columnRepository.findByIdAndBoardId(columnId, boardId) ?: throw ColumnNotFoundException(columnId)

    private fun touch(
        board: Board,
        now: Instant,
    ) {
        boardRepository.save(board.copy(updatedAt = now))
    }

    private companion object {
        const val POSITION_FIELD = "position"
    }
}
