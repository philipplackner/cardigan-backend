package com.plcoding.cardigan.board.api.dto

import com.plcoding.cardigan.board.api.validation.ValidBoardKey
import com.plcoding.cardigan.common.api.validation.Required
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.servlet.http.Part

/**
 * The parts of an import upload. [file] is a servlet [Part], because Spring only treats a part
 * with a file name as a file, and the file name doesn't matter here.
 */
data class ImportBoardRequest(
    @Required
    @Schema(type = "string", format = "binary")
    val file: Part?,
    @ValidBoardKey
    val key: String?,
)
