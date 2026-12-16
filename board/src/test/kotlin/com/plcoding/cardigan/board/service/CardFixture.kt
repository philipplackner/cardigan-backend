package com.plcoding.cardigan.board.service

import com.plcoding.cardigan.board.domain.model.Board
import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.Column
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.model.LabelColor
import com.plcoding.cardigan.board.fake.FakeBoardRepository
import com.plcoding.cardigan.board.fake.FakeCardRepository
import com.plcoding.cardigan.board.fake.FakeColumnRepository
import com.plcoding.cardigan.board.fake.FakeLabelRepository
import java.time.Instant
import java.util.UUID

/** The fakes a card test needs and builders that store boards, columns, cards and labels from [start]. */
internal class CardFixture(
    private val start: Instant,
) {
    val cards = FakeCardRepository()
    val columns = FakeColumnRepository(cards)
    val boards = FakeBoardRepository(columns, cards)
    val labels = FakeLabelRepository()

    fun board(
        ownerId: UUID,
        key: String = "CRD",
        lastCardNumber: Int = 0,
        updatedAt: Instant = start,
    ): Board = boards.save(Board(UUID.randomUUID(), ownerId, "Roadmap", key, start, updatedAt, lastCardNumber))

    fun column(board: Board): Column {
        val position = columns.countByBoardId(board.id)
        return columns.save(Column(UUID.randomUUID(), board.id, "Column $position", position, start, start))
    }

    fun label(
        ownerId: UUID,
        name: String,
    ): Label = labels.save(Label(UUID.randomUUID(), ownerId, name, LabelColor.RED, start, start))

    /** Stores a card at the end of the column and raises the board's counter to its number if needed. */
    fun card(
        column: Column,
        title: String,
        vararg labels: Label,
        description: String = "",
    ): Card {
        val number = (cards.findAllByBoardId(column.boardId).maxOfOrNull { it.number } ?: 0) + 1
        val board = boards.all.single { it.id == column.boardId }
        if (board.lastCardNumber < number) boards.save(board.copy(lastCardNumber = number))
        return cards.save(
            Card(
                id = UUID.randomUUID(),
                boardId = column.boardId,
                columnId = column.id,
                number = number,
                title = title,
                description = description,
                labels = labels.toList(),
                position = cards.countByColumnId(column.id),
                createdAt = start,
                updatedAt = start,
            ),
        )
    }

    fun stored(board: Board): Board = boards.all.single { it.id == board.id }

    fun stored(card: Card): Card = cards.all.single { it.id == card.id }
}
