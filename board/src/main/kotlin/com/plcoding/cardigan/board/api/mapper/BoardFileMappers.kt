package com.plcoding.cardigan.board.api.mapper

import com.plcoding.cardigan.board.api.dto.BoardFileBoardDto
import com.plcoding.cardigan.board.api.dto.BoardFileCardDto
import com.plcoding.cardigan.board.api.dto.BoardFileColumnDto
import com.plcoding.cardigan.board.api.dto.BoardFileDto
import com.plcoding.cardigan.board.api.dto.BoardFileLabelDto
import com.plcoding.cardigan.board.api.dto.ImportBoardRequest
import com.plcoding.cardigan.board.domain.model.BoardExport
import com.plcoding.cardigan.board.domain.model.BoardWithColumns
import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.model.normalizeBoardKey
import com.plcoding.cardigan.board.domain.model.sortedByName
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.Part
import java.time.LocalDate
import java.time.ZoneOffset

internal const val BOARD_FILE_FORMAT = "cardigan.board"
internal const val BOARD_FILE_FORMAT_VERSION = 1

/** The export file, with columns and cards in position order and all label lists sorted by name. */
fun BoardExport.toBoardFileDto(): BoardFileDto =
    BoardFileDto(
        format = BOARD_FILE_FORMAT,
        formatVersion = BOARD_FILE_FORMAT_VERSION,
        exportedAt = exportedAt,
        board = content.toBoardFileBoardDto(),
    )

/** The board key and the UTC date of the export, such as `CRD-2026-11-04.json`. */
fun BoardExport.toFileName(): String = "${content.board.key}-${LocalDate.ofInstant(exportedAt, ZoneOffset.UTC)}.json"

/** The first `file` part and the first `key` part, read as UTF-8. The query string is ignored. */
fun HttpServletRequest.toImportBoardRequest(): ImportBoardRequest =
    ImportBoardRequest(
        file = getPart("file"),
        key = getPart("key")?.readContent()?.toString(Charsets.UTF_8),
    )

/** The content of the file of a validated request. */
fun ImportBoardRequest.toFileContent(): ByteArray = checkNotNull(file).readContent()

/** The normalized key of a validated request, or null when the request didn't send one. */
fun ImportBoardRequest.toBoardKey(): String? = key?.let(::normalizeBoardKey)

private fun Part.readContent(): ByteArray = inputStream.use { it.readAllBytes() }

private fun BoardWithColumns.toBoardFileBoardDto(): BoardFileBoardDto {
    val cardsByColumn = cards.groupBy { it.columnId }
    return BoardFileBoardDto(
        name = board.name,
        key = board.key,
        labels =
            cards
                .flatMap { it.labels }
                .distinctBy { it.id }
                .sortedByName()
                .map { it.toBoardFileLabelDto() },
        columns =
            columns
                .sortedBy { it.position }
                .map { column ->
                    BoardFileColumnDto(
                        name = column.name,
                        cards =
                            cardsByColumn[column.id]
                                .orEmpty()
                                .sortedBy { it.position }
                                .map { it.toBoardFileCardDto() },
                    )
                },
    )
}

private fun Label.toBoardFileLabelDto(): BoardFileLabelDto =
    BoardFileLabelDto(name = name, color = color.toLabelColorDto())

private fun Card.toBoardFileCardDto(): BoardFileCardDto =
    BoardFileCardDto(
        number = number,
        title = title,
        description = description,
        labels = labels.sortedByName().map { it.name },
        createdAt = createdAt,
        updatedAt = updatedAt,
    )
