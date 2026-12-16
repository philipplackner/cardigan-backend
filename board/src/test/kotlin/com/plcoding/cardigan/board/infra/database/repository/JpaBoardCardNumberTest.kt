package com.plcoding.cardigan.board.infra.database.repository

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import java.util.UUID

class JpaBoardCardNumberTest : BoardPersistenceTest() {
    // tests.md: be-cards C43
    @Test
    fun `board row written without the counter gets 0 from the database`() {
        val id = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        entityManager.entityManager
            .createNativeQuery(
                """
                INSERT INTO board_service.boards (id, owner_id, name, key, created_at, updated_at)
                VALUES (?1, ?2, 'Roadmap', 'CRD', now(), now())
                """,
            ).setParameter(1, id)
            .setParameter(2, ownerId)
            .executeUpdate()

        assertThat(boards.findByIdAndOwnerId(id, ownerId)?.lastCardNumber).isEqualTo(0)
    }

    // tests.md: be-cards C43
    @Test
    fun `raised counter of a stored board reads back`() {
        val board = boards.save(board().copy(lastCardNumber = 0))
        flushAndClear()

        boards.save(board.copy(lastCardNumber = 1_000_000_001))
        flushAndClear()

        assertThat(boards.findByIdAndOwnerId(board.id, board.ownerId)?.lastCardNumber).isEqualTo(1_000_000_001)
    }
}
