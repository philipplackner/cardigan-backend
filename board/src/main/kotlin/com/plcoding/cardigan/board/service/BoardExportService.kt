package com.plcoding.cardigan.board.service

import com.plcoding.cardigan.board.domain.exception.BoardNotFoundException
import com.plcoding.cardigan.board.domain.model.BoardExport
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

@Service
class BoardExportService(
    private val boardService: BoardService,
    private val clock: Clock,
) {
    /**
     * The owner's board with all its content. Throws [BoardNotFoundException] unless it exists.
     *
     * [BoardService.get] joins this transaction, so the snapshot isolation and the time limit are set here.
     */
    @Transactional(
        readOnly = true,
        isolation = Isolation.REPEATABLE_READ,
        timeoutString = "\${cardigan.board.export-timeout-seconds:30}",
    )
    fun export(
        ownerId: UUID,
        boardId: UUID,
    ): BoardExport = BoardExport(content = boardService.get(ownerId, boardId), exportedAt = clock.instant())
}
