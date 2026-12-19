package com.plcoding.cardigan.board.api.mapper

import com.plcoding.cardigan.board.api.dto.BoardFileDto
import com.plcoding.cardigan.board.domain.model.BoardExport

/** The export file, with columns and cards in position order and all label lists sorted by name. */
fun BoardExport.toBoardFileDto(): BoardFileDto = TODO()

/** The board key and the UTC date of the export, such as `CRD-2026-11-04.json`. */
fun BoardExport.toFileName(): String = TODO()
