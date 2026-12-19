package com.plcoding.cardigan.board.infra.database.repository

import com.plcoding.cardigan.board.domain.exception.LabelNameAlreadyUsedException
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.repository.LabelRepository
import com.plcoding.cardigan.board.infra.config.BoardProperties
import com.plcoding.cardigan.board.infra.database.entity.LabelEntity
import com.plcoding.cardigan.board.infra.database.mapper.toLabel
import com.plcoding.cardigan.board.infra.database.mapper.toLabelEntity
import jakarta.persistence.EntityManager
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JpaLabelRepository(
    private val springDataLabelRepository: SpringDataLabelRepository,
    private val entityManager: EntityManager,
    private val boardProperties: BoardProperties,
) : LabelRepository {
    override fun findByIdAndOwnerId(
        id: UUID,
        ownerId: UUID,
    ): Label? = springDataLabelRepository.findByIdAndOwnerId(id, ownerId)?.toLabel()

    override fun findByIdAndOwnerIdForUpdate(
        id: UUID,
        ownerId: UUID,
    ): Label? {
        entityManager.limitLockWait(boardProperties.lockTimeout)
        return springDataLabelRepository.findWithLockByIdAndOwnerId(id, ownerId)?.toLabel()
    }

    override fun findAllByOwnerId(ownerId: UUID): List<Label> =
        springDataLabelRepository.findAllByOwnerId(ownerId).map { it.toLabel() }

    override fun findAllByIdsAndOwnerId(
        ids: Set<UUID>,
        ownerId: UUID,
    ): List<Label> {
        if (ids.isEmpty()) return emptyList()
        return springDataLabelRepository.findAllByIdInAndOwnerId(ids, ownerId).map { it.toLabel() }
    }

    override fun lockAllByIdsAndOwnerId(
        ids: Set<UUID>,
        ownerId: UUID,
    ): List<Label> {
        if (ids.isEmpty()) return emptyList()
        entityManager.limitLockWait(boardProperties.lockTimeout)
        return springDataLabelRepository.findWithSharedLockByIdInAndOwnerIdOrderByIdAsc(ids, ownerId).map {
            it.toLabel()
        }
    }

    override fun lockAllByNameKeysAndOwnerId(
        nameKeys: Set<String>,
        ownerId: UUID,
    ): List<Label> {
        if (nameKeys.isEmpty()) return emptyList()
        return springDataLabelRepository.findWithSharedLockByNameKeyInAndOwnerIdOrderByIdAsc(nameKeys, ownerId).map {
            it.toLabel()
        }
    }

    override fun existsByOwnerAndNameKey(
        ownerId: UUID,
        nameKey: String,
    ): Boolean = springDataLabelRepository.existsByOwnerIdAndNameKey(ownerId, nameKey)

    // Flushes right away, so a name clash that only the database sees surfaces here and not at commit.
    override fun save(label: Label): Label =
        try {
            springDataLabelRepository.saveAndFlush(label.toLabelEntity()).toLabel()
        } catch (e: DataIntegrityViolationException) {
            if (e.violatesNameUniqueness()) throw LabelNameAlreadyUsedException() else throw e
        }

    // why: native, because a unique violation in a JPA insert would abort the whole transaction.
    override fun insertAllUnlessNameUsed(labels: List<Label>) {
        if (labels.isEmpty()) return
        entityManager.createNativeQuery("SAVEPOINT $INSERT_SAVEPOINT").executeUpdate()
        entityManager
            .createNativeQuery(INSERT_UNLESS_NAME_USED)
            .setParameter("ids", labels.map { it.id }.toTypedArray())
            .setParameter("ownerIds", labels.map { it.ownerId }.toTypedArray())
            .setParameter("names", labels.map { it.name }.toTypedArray())
            .setParameter("nameKeys", labels.map { it.nameKey }.toTypedArray())
            .setParameter("colors", labels.map { it.color.name }.toTypedArray())
            .setParameter("createdAts", labels.map { it.createdAt }.toTypedArray())
            .setParameter("updatedAts", labels.map { it.updatedAt }.toTypedArray())
            .executeUpdate()
    }

    // why: a delete would keep others waiting for the names until the transaction ends.
    override fun undoInsertAll(labels: List<Label>) {
        if (labels.isEmpty()) return
        entityManager.createNativeQuery("ROLLBACK TO SAVEPOINT $INSERT_SAVEPOINT").executeUpdate()
    }

    override fun deleteByIdAndOwnerId(
        id: UUID,
        ownerId: UUID,
    ): Int = springDataLabelRepository.deleteByIdAndOwnerId(id, ownerId)

    private fun DataIntegrityViolationException.violatesNameUniqueness(): Boolean =
        generateSequence<Throwable>(this) { it.cause?.takeIf { cause -> cause !== it } }
            .filterIsInstance<ConstraintViolationException>()
            .any { it.constraintName == LabelEntity.OWNER_NAME_KEY_UNIQUE }

    private companion object {
        const val INSERT_SAVEPOINT = "label_insert"

        // Inserts in name key order, so two imports with the same new labels can't deadlock.
        const val INSERT_UNLESS_NAME_USED = """
            INSERT INTO board_service.labels (id, owner_id, name, name_key, color, created_at, updated_at)
            SELECT *
            FROM unnest(
                CAST(:ids AS uuid[]),
                CAST(:ownerIds AS uuid[]),
                CAST(:names AS text[]),
                CAST(:nameKeys AS text[]),
                CAST(:colors AS text[]),
                CAST(:createdAts AS timestamptz[]),
                CAST(:updatedAts AS timestamptz[])
            ) AS label (id, owner_id, name, name_key, color, created_at, updated_at)
            ORDER BY name_key
            ON CONFLICT (owner_id, name_key) DO NOTHING
        """
    }
}
