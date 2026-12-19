package com.plcoding.cardigan.board.api.controller

import com.plcoding.cardigan.board.api.dto.BoardFileDto
import com.plcoding.cardigan.board.api.mapper.toBoardFileDto
import com.plcoding.cardigan.board.api.mapper.toFileName
import com.plcoding.cardigan.board.service.BoardExportService
import com.plcoding.cardigan.common.api.openapi.ApiErrors
import com.plcoding.cardigan.common.api.requestUserId
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import com.plcoding.cardigan.common.domain.exception.StatusCodes
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/boards")
@Tag(name = "Boards")
class BoardFileController(
    private val exportService: BoardExportService,
) {
    @GetMapping("/{boardId}/export")
    @Operation(operationId = "exportBoard", summary = "Download a board as a JSON file")
    @ApiResponse(
        responseCode = "200",
        description = "OK",
        content = [
            Content(
                mediaType = MediaType.APPLICATION_JSON_VALUE,
                schema = Schema(type = "string", format = "binary"),
            ),
        ],
    )
    @ApiErrors(StatusCodes.NOT_FOUND, ErrorCode.NOT_FOUND)
    fun exportBoard(
        @PathVariable boardId: UUID,
    ): ResponseEntity<BoardFileDto> {
        val export = exportService.export(requestUserId, boardId)
        val disposition =
            ContentDisposition
                .attachment()
                .filename(export.toFileName())
                .build()
        return ResponseEntity
            .ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
            .body(export.toBoardFileDto())
    }
}
