package com.plcoding.cardigan.board.domain.model

import com.plcoding.cardigan.board.domain.text.foldCase
import java.time.Instant

/** A complete board at the moment of its export. */
data class BoardExport(
    val content: BoardWithColumns,
    val exportedAt: Instant,
)

/**
 * The normalized, valid content of an export file. [key] is the key of the new board, which can
 * differ from the one in the file.
 */
data class BoardImport(
    val name: String,
    val key: String,
    val labels: List<ImportedLabel>,
    val columns: List<ImportedColumn>,
)

/** A label declared in an export file. [nameKey] is the case-folded [name], unique in the file. */
data class ImportedLabel(
    val name: String,
    val color: LabelColor,
) {
    val nameKey: String = foldCase(name)
}

/** A column in an export file, with its cards in position order. */
data class ImportedColumn(
    val name: String,
    val cards: List<ImportedCard>,
)

/** A card in an export file. [labelKeys] holds case-folded names that all exist in [BoardImport.labels]. */
data class ImportedCard(
    val number: Int,
    val title: String,
    val description: String,
    val labelKeys: Set<String>,
)
