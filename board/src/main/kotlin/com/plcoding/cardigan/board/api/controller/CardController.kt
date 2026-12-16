package com.plcoding.cardigan.board.api.controller

import com.plcoding.cardigan.board.api.dto.CardDto
import com.plcoding.cardigan.board.api.dto.CardListDto
import com.plcoding.cardigan.board.api.dto.CreateCardRequest
import com.plcoding.cardigan.board.api.dto.MoveCardRequest
import com.plcoding.cardigan.board.api.dto.UpdateCardRequest
import com.plcoding.cardigan.board.api.mapper.toCardChanges
import com.plcoding.cardigan.board.api.mapper.toCardDto
import com.plcoding.cardigan.board.api.mapper.toCardListDto
import com.plcoding.cardigan.board.api.mapper.toCardTitle
import com.plcoding.cardigan.board.api.mapper.toColumnId
import com.plcoding.cardigan.board.api.mapper.toPosition
import com.plcoding.cardigan.board.api.mapper.wellFormedColumnId
import com.plcoding.cardigan.board.api.mapper.wellFormedLabelIds
import com.plcoding.cardigan.board.service.CardService
import com.plcoding.cardigan.board.service.ColumnService
import com.plcoding.cardigan.common.api.openapi.ApiErrors
import com.plcoding.cardigan.common.api.requestUserId
import com.plcoding.cardigan.common.api.validation.RequestValidator
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import com.plcoding.cardigan.common.domain.exception.StatusCodes
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** A card is created under its column. Everything else addresses it through its board, which never changes. */
@RestController
@RequestMapping("/api/v1/boards/{boardId}")
@Tag(name = "Cards")
class CardController(
    private val cardService: CardService,
    private val columnService: ColumnService,
    private val requestValidator: RequestValidator,
) {
    @PostMapping("/columns/{columnId}/cards")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createCard", summary = "Add a card at the end of a column")
    @ApiErrors(StatusCodes.BAD_REQUEST, ErrorCode.VALIDATION_FAILED)
    @ApiErrors(StatusCodes.NOT_FOUND, ErrorCode.NOT_FOUND)
    fun createCard(
        @RequestBody request: CreateCardRequest,
        @PathVariable boardId: UUID,
        @PathVariable columnId: UUID,
    ): CardDto {
        columnService.get(requestUserId, boardId, columnId)
        requestValidator.validate(request)
        return cardService.create(requestUserId, boardId, columnId, request.toCardTitle()).toCardDto()
    }

    @GetMapping("/cards/{cardId}")
    @Operation(operationId = "getCard", summary = "Get a card")
    @ApiErrors(StatusCodes.NOT_FOUND, ErrorCode.NOT_FOUND)
    fun getCard(
        @PathVariable boardId: UUID,
        @PathVariable cardId: UUID,
    ): CardDto = cardService.get(requestUserId, boardId, cardId).toCardDto()

    @PatchMapping("/cards/{cardId}")
    @Operation(operationId = "updateCard", summary = "Change a card's title, description or labels")
    @ApiErrors(StatusCodes.BAD_REQUEST, ErrorCode.VALIDATION_FAILED)
    @ApiErrors(StatusCodes.NOT_FOUND, ErrorCode.NOT_FOUND)
    fun updateCard(
        @RequestBody request: UpdateCardRequest,
        @PathVariable boardId: UUID,
        @PathVariable cardId: UUID,
    ): CardDto {
        val ownerId = requestUserId
        cardService.get(ownerId, boardId, cardId)
        cardService.requireLabels(ownerId, request.wellFormedLabelIds())
        requestValidator.validate(request)
        return cardService.update(ownerId, boardId, cardId, request.toCardChanges()).toCardDto()
    }

    @PostMapping("/cards/{cardId}/move")
    @Operation(
        operationId = "moveCard",
        summary = "Move a card to a position in a column and get all cards of the source and target column",
    )
    @ApiErrors(StatusCodes.BAD_REQUEST, ErrorCode.VALIDATION_FAILED)
    @ApiErrors(StatusCodes.NOT_FOUND, ErrorCode.NOT_FOUND)
    fun moveCard(
        @RequestBody request: MoveCardRequest,
        @PathVariable boardId: UUID,
        @PathVariable cardId: UUID,
    ): CardListDto {
        val ownerId = requestUserId
        cardService.get(ownerId, boardId, cardId)
        request.wellFormedColumnId()?.let { columnService.get(ownerId, boardId, it) }
        requestValidator.validate(request)
        return cardService
            .move(ownerId, boardId, cardId, request.toColumnId(), request.toPosition())
            .toCardListDto()
    }

    @DeleteMapping("/cards/{cardId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteCard", summary = "Delete a card")
    @ApiErrors(StatusCodes.NOT_FOUND, ErrorCode.NOT_FOUND)
    fun deleteCard(
        @PathVariable boardId: UUID,
        @PathVariable cardId: UUID,
    ) {
        cardService.delete(requestUserId, boardId, cardId)
    }
}
