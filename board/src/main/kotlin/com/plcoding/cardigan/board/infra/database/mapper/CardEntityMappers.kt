package com.plcoding.cardigan.board.infra.database.mapper

import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.infra.database.entity.BoardEntity
import com.plcoding.cardigan.board.infra.database.entity.CardEntity
import com.plcoding.cardigan.board.infra.database.entity.ColumnEntity

/** [labels] are the card's labels, which the entity doesn't hold. */
fun CardEntity.toCard(labels: List<Label>): Card =
    Card(
        id = id,
        boardId = board.id,
        columnId = column.id,
        number = number,
        title = title,
        description = description,
        labels = labels,
        position = position,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

/**
 * [board] and [column] are references that only supply the foreign keys. The card's labels are
 * stored separately.
 */
fun Card.toCardEntity(
    board: BoardEntity,
    column: ColumnEntity,
): CardEntity =
    CardEntity(
        id = id,
        board = board,
        column = column,
        number = number,
        title = title,
        description = description,
        position = position,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )
