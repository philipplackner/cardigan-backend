// Named after the export file, because the import model belongs here too.
@file:Suppress("ktlint:standard:filename", "MatchingDeclarationName")

package com.plcoding.cardigan.board.domain.model

import java.time.Instant

/** A complete board at the moment of its export. */
data class BoardExport(
    val content: BoardWithColumns,
    val exportedAt: Instant,
)
