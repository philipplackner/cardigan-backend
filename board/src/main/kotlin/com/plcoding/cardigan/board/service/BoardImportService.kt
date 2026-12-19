package com.plcoding.cardigan.board.service

import com.plcoding.cardigan.board.domain.exception.BoardKeyAlreadyUsedException
import com.plcoding.cardigan.board.domain.model.BoardImport
import com.plcoding.cardigan.board.domain.model.BoardWithColumns
import com.plcoding.cardigan.board.domain.repository.BoardRepository
import com.plcoding.cardigan.board.domain.repository.CardRepository
import com.plcoding.cardigan.board.domain.repository.ColumnRepository
import com.plcoding.cardigan.board.domain.repository.LabelRepository
import org.springframework.stereotype.Service
import java.time.Clock
import java.util.UUID

@Service
class BoardImportService(
    private val boardRepository: BoardRepository,
    private val columnRepository: ColumnRepository,
    private val cardRepository: CardRepository,
    private val labelRepository: LabelRepository,
    private val clock: Clock,
) {
    /**
     * Stores the file as a new board of the owner, all or nothing. Throws
     * [BoardKeyAlreadyUsedException] when the owner already has a board with the key.
     */
    fun importBoard(
        ownerId: UUID,
        file: BoardImport,
    ): BoardWithColumns = TODO()
}
