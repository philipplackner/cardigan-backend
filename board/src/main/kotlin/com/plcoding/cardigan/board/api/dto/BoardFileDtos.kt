package com.plcoding.cardigan.board.api.dto

import java.time.Instant

/** The content of an export file. The property order is the field order in the file. */
data class BoardFileDto(
    val format: String,
    val formatVersion: Int,
    val exportedAt: Instant,
    val board: BoardFileBoardDto,
)

data class BoardFileBoardDto(
    val name: String,
    val key: String,
    val labels: List<BoardFileLabelDto>,
    val columns: List<BoardFileColumnDto>,
)

data class BoardFileLabelDto(
    val name: String,
    val color: LabelColorDto,
)

data class BoardFileColumnDto(
    val name: String,
    val cards: List<BoardFileCardDto>,
)

/** A card in an export file. [labels] holds label names that all exist in [BoardFileBoardDto.labels]. */
data class BoardFileCardDto(
    val number: Int,
    val title: String,
    val description: String,
    val labels: List<String>,
    val createdAt: Instant,
    val updatedAt: Instant,
)
