package com.plcoding.cardigan.board.domain.repository

import com.plcoding.cardigan.board.domain.model.Label
import java.util.UUID

/** Every query is scoped to an owner, so another user's label looks like a missing one. */
interface LabelRepository {
    fun findByIdAndOwnerId(
        id: UUID,
        ownerId: UUID,
    ): Label?

    /** Like [findByIdAndOwnerId], and locks the label until the transaction ends. */
    fun findByIdAndOwnerIdForUpdate(
        id: UUID,
        ownerId: UUID,
    ): Label?

    fun findAllByOwnerId(ownerId: UUID): List<Label>

    /** The labels of the owner among [ids]. IDs that name no label of the owner are left out. */
    fun findAllByIdsAndOwnerId(
        ids: Set<UUID>,
        ownerId: UUID,
    ): List<Label>

    /**
     * Like [findAllByIdsAndOwnerId], and takes a shared lock on the labels until the transaction
     * ends. Nobody can change or delete them meanwhile, but others can take the same lock.
     */
    fun lockAllByIdsAndOwnerId(
        ids: Set<UUID>,
        ownerId: UUID,
    ): List<Label>

    /** The owner's labels with one of the name keys. Takes a shared lock until the transaction ends. */
    fun lockAllByNameKeysAndOwnerId(
        nameKeys: Set<String>,
        ownerId: UUID,
    ): List<Label>

    fun existsByOwnerAndNameKey(
        ownerId: UUID,
        nameKey: String,
    ): Boolean

    /**
     * Stores the label right away.
     *
     * @throws com.plcoding.cardigan.board.domain.exception.LabelNameAlreadyUsedException when another
     * label of the owner has the same name key, also when a concurrent request stored it first.
     */
    fun save(label: Label): Label

    /** Inserts the labels and silently skips those whose name key the owner already uses. */
    fun insertAllUnlessNameUsed(labels: List<Label>)

    /**
     * Takes back the last [insertAllUnlessNameUsed] of the current transaction, which got [labels].
     * Requests that wait for one of their names go on.
     */
    fun undoInsertAll(labels: List<Label>) {
        labels.forEach { deleteByIdAndOwnerId(it.id, it.ownerId) }
    }

    /** Returns the number of deleted labels, 0 or 1. */
    fun deleteByIdAndOwnerId(
        id: UUID,
        ownerId: UUID,
    ): Int
}
