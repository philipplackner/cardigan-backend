package com.plcoding.cardigan.board.service

import com.plcoding.cardigan.board.domain.exception.LabelNameAlreadyUsedException
import com.plcoding.cardigan.board.domain.exception.LabelNotFoundException
import com.plcoding.cardigan.board.domain.model.Board
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.model.LabelChanges
import com.plcoding.cardigan.board.domain.model.LabelColor
import com.plcoding.cardigan.board.domain.model.sortedByName
import com.plcoding.cardigan.board.domain.repository.BoardRepository
import com.plcoding.cardigan.board.domain.repository.CardRepository
import com.plcoding.cardigan.board.domain.repository.LabelRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

@Service
class LabelService(
    private val labelRepository: LabelRepository,
    private val clock: Clock,
    private val boardRepository: BoardRepository,
    private val cardRepository: CardRepository,
) {
    /** Creates a label from an already normalized [name]. */
    @Transactional
    fun create(
        ownerId: UUID,
        name: String,
        color: LabelColor,
    ): Label {
        val now = clock.instant()
        val label =
            Label(
                id = UUID.randomUUID(),
                ownerId = ownerId,
                name = name,
                color = color,
                createdAt = now,
                updatedAt = now,
            )
        if (labelRepository.existsByOwnerAndNameKey(ownerId, label.nameKey)) {
            throw LabelNameAlreadyUsedException()
        }
        return labelRepository.save(label)
    }

    /** All labels of the owner, ordered by the code points of the case-folded name. */
    @Transactional(readOnly = true)
    fun list(ownerId: UUID): List<Label> = labelRepository.findAllByOwnerId(ownerId).sortedByName()

    @Transactional(readOnly = true)
    fun get(
        ownerId: UUID,
        labelId: UUID,
    ): Label = labelRepository.findByIdAndOwnerId(labelId, ownerId) ?: throw LabelNotFoundException(labelId)

    /**
     * Applies the sent fields. `updatedAt` moves only when the name or the color really differs; a
     * name that differs only in letter case is a change.
     */
    @Transactional
    fun update(
        ownerId: UUID,
        labelId: UUID,
        changes: LabelChanges,
    ): Label {
        val stored =
            labelRepository.findByIdAndOwnerIdForUpdate(labelId, ownerId)
                ?: throw LabelNotFoundException(labelId)
        val changed =
            stored.copy(
                name = changes.name ?: stored.name,
                color = changes.color ?: stored.color,
            )
        if (changed == stored) return stored

        if (changed.nameKey != stored.nameKey && labelRepository.existsByOwnerAndNameKey(ownerId, changed.nameKey)) {
            throw LabelNameAlreadyUsedException()
        }
        return labelRepository.save(changed.copy(updatedAt = clock.instant()))
    }

    /**
     * Deletes the label and removes it from every card. `updatedAt` of those cards and their boards
     * moves. Waits for the lock of every affected board.
     */
    @Transactional
    fun delete(
        ownerId: UUID,
        labelId: UUID,
    ) {
        labelRepository.findByIdAndOwnerIdForUpdate(labelId, ownerId) ?: throw LabelNotFoundException(labelId)
        val boards = lockBoardsWithLabel(ownerId, labelId)
        val now = clock.instant()
        // Read again, because a change that held a board's lock may have removed the label there.
        val affectedIds = cardRepository.findBoardIdsByLabelId(labelId)
        cardRepository.detachLabel(labelId, now)
        boards
            .filter { it.id in affectedIds }
            .forEach { boardRepository.save(it.copy(updatedAt = now)) }
        labelRepository.deleteByIdAndOwnerId(labelId, ownerId)
    }

    // The locked label can't be attached anywhere meanwhile, so no further board can join. A fixed
    // order keeps two label deletes from waiting for each other.
    private fun lockBoardsWithLabel(
        ownerId: UUID,
        labelId: UUID,
    ): List<Board> =
        cardRepository
            .findBoardIdsByLabelId(labelId)
            .sortedBy { it.toString() }
            .mapNotNull { boardRepository.lockByIdAndOwner(it, ownerId) }
}
