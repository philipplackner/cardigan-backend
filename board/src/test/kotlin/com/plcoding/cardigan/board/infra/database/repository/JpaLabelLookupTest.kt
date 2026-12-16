package com.plcoding.cardigan.board.infra.database.repository

import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEmpty
import org.junit.jupiter.api.Test
import java.util.UUID

class JpaLabelLookupTest : CardPersistenceTest() {
    // tests.md: be-cards C44
    @Test
    fun `lookup by IDs returns only the owner's labels among them`() {
        val bug = savedLabel("Bug")
        val docs = savedLabel("Docs")
        val foreign = savedLabel("Bug", ownerId = UUID.randomUUID())
        flushAndClear()
        val ids = setOf(bug.id, foreign.id, docs.id, UUID.randomUUID())

        assertThat(labels.findAllByIdsAndOwnerId(ids, owner)).containsExactlyInAnyOrder(bug, docs)
        assertThat(labels.findAllByIdsAndOwnerId(emptySet(), owner)).isEmpty()
    }

    // tests.md: be-cards C44
    @Test
    fun `locking lookup by IDs returns only the owner's labels among them`() {
        val bug = savedLabel("Bug")
        val docs = savedLabel("Docs")
        val foreign = savedLabel("Bug", ownerId = UUID.randomUUID())
        flushAndClear()
        val ids = setOf(bug.id, foreign.id, docs.id, UUID.randomUUID())

        assertThat(labels.lockAllByIdsAndOwnerId(ids, owner)).containsExactlyInAnyOrder(bug, docs)
        assertThat(labels.lockAllByIdsAndOwnerId(emptySet(), owner)).isEmpty()
    }
}
