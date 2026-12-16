package com.plcoding.cardigan.board.api.mapper

import com.plcoding.cardigan.board.api.dto.BoardDto
import com.plcoding.cardigan.board.api.dto.BoardListDto
import com.plcoding.cardigan.board.api.dto.BoardSummaryDto
import com.plcoding.cardigan.board.api.dto.CreateBoardRequest
import com.plcoding.cardigan.board.api.dto.UpdateBoardRequest
import com.plcoding.cardigan.board.domain.model.BoardSummary
import com.plcoding.cardigan.board.domain.model.BoardWithColumns
import com.plcoding.cardigan.board.domain.model.normalizeBoardKey
import com.plcoding.cardigan.common.domain.text.normalizeText

fun BoardWithColumns.toBoardDto(): BoardDto =
    BoardDto(
        id = board.id,
        name = board.name,
        key = board.key,
        createdAt = board.createdAt,
        updatedAt = board.updatedAt,
        columns = toBoardColumnDtos(),
    )

fun BoardSummary.toBoardSummaryDto(): BoardSummaryDto =
    BoardSummaryDto(
        id = board.id,
        name = board.name,
        key = board.key,
        cardCount = cardCount,
        createdAt = board.createdAt,
        updatedAt = board.updatedAt,
    )

/** The boards in the given order. */
fun List<BoardSummary>.toBoardListDto(): BoardListDto = BoardListDto(map { it.toBoardSummaryDto() })

/** The normalized name of a validated request. */
fun CreateBoardRequest.toBoardName(): String = normalizeText(checkNotNull(name))

/** The normalized key of a validated request. */
fun CreateBoardRequest.toBoardKey(): String = normalizeBoardKey(checkNotNull(key))

/** The normalized name, or null when the request didn't send one. */
fun UpdateBoardRequest.toBoardName(): String? = name?.let(::normalizeText)
