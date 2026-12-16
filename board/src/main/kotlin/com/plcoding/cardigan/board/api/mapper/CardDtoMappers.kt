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
import java.math.BigInteger
import java.util.UUID

/** The card with its labels sorted by name. */
fun Card.toCardDto(): CardDto = TODO()

/** The cards in the given order. */
fun List<Card>.toCardListDto(): CardListDto = TODO()

/** The columns in ascending position order, each with its cards in ascending position order. */
fun BoardWithColumns.toBoardColumnDtos(): List<BoardColumnDto> = TODO()

/** The normalized title of a validated request. */
fun CreateCardRequest.toCardTitle(): String = TODO()

/** The sent fields of a validated request, with normalized texts. Duplicate label IDs collapse. */
fun UpdateCardRequest.toCardChanges(): CardChanges = TODO()

/** The label IDs that can be looked up. Skips null and malformed entries, so it works before validation. */
fun UpdateCardRequest.wellFormedLabelIds(): Set<UUID> = TODO()

/** The target column of a validated request. */
fun MoveCardRequest.toColumnId(): UUID = TODO()

/** The target position of a validated request. */
fun MoveCardRequest.toPosition(): BigInteger = TODO()

/** The target column, or null when it is missing or malformed, so it works before validation. */
fun MoveCardRequest.wellFormedColumnId(): UUID? = TODO()
