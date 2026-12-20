package com.plcoding.cardigan.board.api.controller

import com.plcoding.cardigan.board.api.dto.BoardDto
import com.plcoding.cardigan.board.api.dto.BoardFileDto
import com.plcoding.cardigan.board.api.dto.ImportBoardRequest
import com.plcoding.cardigan.board.api.mapper.toBoardDto
import com.plcoding.cardigan.board.api.mapper.toBoardFileDto
import com.plcoding.cardigan.board.api.mapper.toBoardKey
import com.plcoding.cardigan.board.api.mapper.toFileContent
import com.plcoding.cardigan.board.api.mapper.toFileName
import com.plcoding.cardigan.board.api.mapper.toImportBoardRequest
import com.plcoding.cardigan.board.api.validation.BoardFileReader
import com.plcoding.cardigan.board.service.BoardExportService
import com.plcoding.cardigan.board.service.BoardImportService
import com.plcoding.cardigan.common.api.openapi.ApiErrors
import com.plcoding.cardigan.common.api.requestUserId
import com.plcoding.cardigan.common.api.validation.RequestValidator
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import com.plcoding.cardigan.common.domain.exception.StatusCodes
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.parameters.RequestBody
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/boards")
@Tag(name = "Boards")
class BoardFileController(
    private val exportService: BoardExportService,
    private val importService: BoardImportService,
    private val boardFileReader: BoardFileReader,
    private val requestValidator: RequestValidator,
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

    @PostMapping("/import", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
        operationId = "importBoard",
        summary = "Create a board from an exported JSON file",
        requestBody =
            RequestBody(
                required = true,
                content = [
                    Content(
                        mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
                        schema = Schema(implementation = ImportBoardRequest::class),
                    ),
                ],
            ),
    )
    @ApiErrors(StatusCodes.BAD_REQUEST, ErrorCode.VALIDATION_FAILED)
    @ApiErrors(StatusCodes.CONFLICT, ErrorCode.CONFLICT)
    @ApiErrors(StatusCodes.UNPROCESSABLE_CONTENT, ErrorCode.INVALID_EXPORT_FILE)
    fun importBoard(request: HttpServletRequest): BoardDto {
        val upload = request.toImportBoardRequest()
        requestValidator.validate(upload)
        val file = boardFileReader.read(upload.toFileContent(), upload.toBoardKey())
        return importService.importBoard(requestUserId, file).toBoardDto()
    }
}
