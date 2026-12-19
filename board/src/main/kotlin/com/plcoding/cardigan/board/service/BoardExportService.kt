package com.plcoding.cardigan.board.service

import com.plcoding.cardigan.board.domain.exception.BoardNotFoundException
import com.plcoding.cardigan.board.domain.model.BoardExport
import org.springframework.stereotype.Service
import java.time.Clock
import java.util.UUID

@Service
class BoardExportService(
    private val boardService: BoardService,
    private val clock: Clock,
) {
    /** The owner's board with all its content. Throws [BoardNotFoundException] unless it exists. */
    fun export(
        ownerId: UUID,
        boardId: UUID,
    ): BoardExport = TODO()
}
