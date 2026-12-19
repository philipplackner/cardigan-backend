package com.plcoding.cardigan.board.service

import com.plcoding.cardigan.board.domain.exception.BoardKeyAlreadyUsedException
import com.plcoding.cardigan.board.domain.model.Board
import com.plcoding.cardigan.board.domain.model.BoardImport
import com.plcoding.cardigan.board.domain.model.BoardWithColumns
import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.Column
import com.plcoding.cardigan.board.domain.model.ImportedCard
import com.plcoding.cardigan.board.domain.model.ImportedLabel
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.model.sortedByName
import com.plcoding.cardigan.board.domain.repository.BoardRepository
import com.plcoding.cardigan.board.domain.repository.CardRepository
import com.plcoding.cardigan.board.domain.repository.ColumnRepository
import com.plcoding.cardigan.board.domain.repository.LabelRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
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
     * [BoardKeyAlreadyUsedException] when the owner already has a board with the key. Labels the owner
     * already has are reused as they are.
     *
     * READ_COMMITTED, because it has to see labels that other requests commit while it runs.
     */
    @Transactional(
        isolation = Isolation.READ_COMMITTED,
        timeoutString = "\${cardigan.board.import-timeout-seconds:30}",
    )
    fun importBoard(
        ownerId: UUID,
        file: BoardImport,
    ): BoardWithColumns {
        boardRepository.limitLockWaits()
        val now = clock.instant()
        if (boardRepository.existsByOwnerIdAndKey(ownerId, file.key)) throw BoardKeyAlreadyUsedException(file.key)
        // Labels before the board, the lock order of every other write.
        val labels = resolveLabels(ownerId, file.labels, now)
        val board =
            boardRepository.save(
                Board(
                    id = UUID.randomUUID(),
                    ownerId = ownerId,
                    name = file.name,
                    key = file.key,
                    createdAt = now,
                    updatedAt = now,
                    lastCardNumber =
                        file.columns
                            .flatMap { it.cards }
                            .maxOfOrNull { it.number } ?: 0,
                ),
            )
        val columns =
            file.columns.mapIndexed { position, column ->
                Column(
                    id = UUID.randomUUID(),
                    boardId = board.id,
                    name = column.name,
                    position = position,
                    createdAt = now,
                    updatedAt = now,
                )
            }
        val cards =
            file.columns.zip(columns).flatMap { (imported, column) ->
                imported.cards.mapIndexed { position, card -> card.toCard(column, position, labels, now) }
            }
        columnRepository.insertAll(columns)
        cardRepository.insertAll(cards)
        return BoardWithColumns(board, columns, cards)
    }

    // why: another request can create a label of the file between the lookup and the insert. Before the
    // import waits for the lock of that label, it takes its own inserts back. Otherwise a rename of the
    // label to one of the inserted names would wait for the import while the import waits for it.
    private fun resolveLabels(
        ownerId: UUID,
        imported: List<ImportedLabel>,
        now: Instant,
    ): Map<String, Label> {
        val candidates =
            imported
                .map { Label(UUID.randomUUID(), ownerId, it.name, it.color, createdAt = now, updatedAt = now) }
                .associateBy { it.nameKey }
        while (true) {
            val stored =
                labelRepository
                    .lockAllByNameKeysAndOwnerId(candidates.keys, ownerId)
                    .associateBy { it.nameKey }
            val missing = candidates - stored.keys
            if (missing.isEmpty()) return stored
            val created = missing.values.toList()
            labelRepository.insertAllUnlessNameUsed(created)
            val inserted = labelRepository.findAllByIdsAndOwnerId(created.map { it.id }.toSet(), ownerId)
            if (inserted.size == created.size) return stored + missing
            labelRepository.undoInsertAll(created)
        }
    }

    private fun ImportedCard.toCard(
        column: Column,
        position: Int,
        labels: Map<String, Label>,
        now: Instant,
    ): Card =
        Card(
            id = UUID.randomUUID(),
            boardId = column.boardId,
            columnId = column.id,
            number = number,
            title = title,
            description = description,
            labels = labelKeys.map { labels.getValue(it) }.sortedByName(),
            position = position,
            createdAt = now,
            updatedAt = now,
        )
}
