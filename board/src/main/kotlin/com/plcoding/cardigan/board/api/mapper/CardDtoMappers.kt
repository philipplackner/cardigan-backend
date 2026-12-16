package com.plcoding.cardigan.board.api.mapper

import com.plcoding.cardigan.board.api.dto.BoardColumnDto
import com.plcoding.cardigan.board.api.dto.CardDto
import com.plcoding.cardigan.board.api.dto.CardListDto
import com.plcoding.cardigan.board.api.dto.CreateCardRequest
import com.plcoding.cardigan.board.api.dto.MoveCardRequest
import com.plcoding.cardigan.board.api.dto.UpdateCardRequest
import com.plcoding.cardigan.board.domain.model.BoardWithColumns
import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.CardChanges
import com.plcoding.cardigan.board.domain.model.Column
import com.plcoding.cardigan.board.domain.model.sortedByName
import com.plcoding.cardigan.common.domain.text.normalizeText
import com.plcoding.cardigan.common.domain.text.parseCanonicalUuid
import java.math.BigInteger
import java.util.UUID

/** The card with its labels sorted by name. */
fun Card.toCardDto(): CardDto =
    CardDto(
        id = id,
        columnId = columnId,
        number = number,
        title = title,
        description = description,
        labels = labels.sortedByName().map { it.toLabelDto() },
        position = position,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

/** The cards in the given order. */
fun List<Card>.toCardListDto(): CardListDto = CardListDto(map { it.toCardDto() })

/** The columns in ascending position order, each with its cards in ascending position order. */
fun BoardWithColumns.toBoardColumnDtos(): List<BoardColumnDto> {
    val cardsByColumn = cards.groupBy { it.columnId }
    return columns
        .sortedBy { it.position }
        .map { it.toBoardColumnDto(cardsByColumn[it.id].orEmpty()) }
}

private fun Column.toBoardColumnDto(cards: List<Card>): BoardColumnDto =
    BoardColumnDto(
        id = id,
        name = name,
        position = position,
        createdAt = createdAt,
        updatedAt = updatedAt,
        cards = cards.sortedBy { it.position }.map { it.toCardDto() },
    )

/** The normalized title of a validated request. */
fun CreateCardRequest.toCardTitle(): String = normalizeText(checkNotNull(title))

/** The sent fields of a validated request, with normalized texts. Duplicate label IDs collapse. */
fun UpdateCardRequest.toCardChanges(): CardChanges =
    CardChanges(
        title = title?.let(::normalizeText),
        description = description?.let(::normalizeText),
        labelIds = labelIds?.map { UUID.fromString(checkNotNull(it)) }?.toSet(),
    )

/** The label IDs that can be looked up. Skips null and malformed entries, so it works before validation. */
fun UpdateCardRequest.wellFormedLabelIds(): Set<UUID> =
    labelIds
        .orEmpty()
        .mapNotNull { id -> id?.let(::parseCanonicalUuid) }
        .toSet()

/** The target column of a validated request. */
fun MoveCardRequest.toColumnId(): UUID = UUID.fromString(checkNotNull(columnId))

/** The target position of a validated request. */
fun MoveCardRequest.toPosition(): BigInteger = checkNotNull(position)

/** The target column, or null when it is missing or malformed, so it works before validation. */
fun MoveCardRequest.wellFormedColumnId(): UUID? = columnId?.let(::parseCanonicalUuid)
