package com.plcoding.cardigan.board.service

import com.plcoding.cardigan.board.domain.model.BoardImport
import com.plcoding.cardigan.board.domain.model.ImportedCard
import com.plcoding.cardigan.board.domain.model.ImportedColumn
import com.plcoding.cardigan.board.domain.model.ImportedLabel
import com.plcoding.cardigan.board.domain.model.LabelColor

internal fun importedCard(
    number: Int,
    title: String = "Card $number",
    description: String = "",
    labelKeys: Set<String> = emptySet(),
) = ImportedCard(number, title, description, labelKeys)

/** File F of the test plan as the file reader returns it. */
internal fun importFile(
    key: String = "CRD",
    labels: List<ImportedLabel> =
        listOf(ImportedLabel("Bug", LabelColor.RED), ImportedLabel("Docs", LabelColor.TEAL)),
    columns: List<ImportedColumn> =
        listOf(
            ImportedColumn(
                "To do",
                listOf(importedCard(109, "Ship it"), importedCard(3, "Fix login", labelKeys = setOf("bug"))),
            ),
            ImportedColumn(
                "Done",
                listOf(importedCard(7, "Write docs", "a\nb", labelKeys = setOf("docs", "bug"))),
            ),
        ),
) = BoardImport("Roadmap", key, labels, columns)
