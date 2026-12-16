package com.plcoding.cardigan.board.infra.database.repository

import com.plcoding.cardigan.board.domain.model.Board
import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.Column
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.model.LabelColor
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import java.time.Instant
import java.util.UUID

/** Adds the card and label adapters and their builders to [BoardPersistenceTest]. */
@Import(JpaCardRepository::class, JpaLabelRepository::class)
abstract class CardPersistenceTest : BoardPersistenceTest() {
    @Autowired
    protected lateinit var cards: JpaCardRepository

    @Autowired
    protected lateinit var labels: JpaLabelRepository

    protected val owner: UUID = UUID.randomUUID()

    private val lastNumbers = mutableMapOf<UUID, Int>()

    protected fun savedBoard(key: String = "CRD"): Board = boards.save(board(ownerId = owner, key = key))

    protected fun savedColumn(
        board: Board,
        position: Int = 0,
    ): Column = columns.save(column(board.id, position))

    protected fun savedLabel(
        name: String,
        ownerId: UUID = owner,
    ): Label = labels.save(Label(UUID.randomUUID(), ownerId, name, LabelColor.RED, now, now))

    /** An unsaved card with the next free number of its board. */
    protected fun card(
        column: Column,
        position: Int,
        vararg labels: Label,
        number: Int = (lastNumbers[column.boardId] ?: 0) + 1,
        title: String = "Card $number",
        description: String = "",
        createdAt: Instant = now,
        updatedAt: Instant = createdAt,
    ): Card {
        lastNumbers[column.boardId] = number
        return Card(
            id = UUID.randomUUID(),
            boardId = column.boardId,
            columnId = column.id,
            number = number,
            title = title,
            description = description,
            labels = labels.toList(),
            position = position,
            createdAt = createdAt,
            updatedAt = updatedAt,
        )
    }

    protected fun savedCard(
        column: Column,
        position: Int,
        vararg labels: Label,
    ): Card = card(column, position, *labels).also { cards.save(it) }

    /** The card with its labels in a fixed order, because a card's labels have none. */
    protected fun Card.comparable(): Card = copy(labels = labels.sortedBy { it.id.toString() })

    protected fun List<Card>.comparable(): List<Card> = map { it.comparable() }

    protected fun stored(card: Card): Card? = cards.findByIdAndBoardId(card.id, card.boardId)?.comparable()
}
