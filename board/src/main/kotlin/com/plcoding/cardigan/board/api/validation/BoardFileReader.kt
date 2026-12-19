package com.plcoding.cardigan.board.api.validation

import com.plcoding.cardigan.board.domain.model.BoardImport
import com.plcoding.cardigan.common.domain.exception.InvalidExportFileException
import org.springframework.stereotype.Component

/** Reads and checks the content of an export file. */
@Component
class BoardFileReader {
    /**
     * The normalized content of the file. [key] is the normalized key part, or null to use the
     * file's key. Throws [InvalidExportFileException] at the first violation.
     */
    fun read(
        content: ByteArray,
        key: String?,
    ): BoardImport = TODO()
}
