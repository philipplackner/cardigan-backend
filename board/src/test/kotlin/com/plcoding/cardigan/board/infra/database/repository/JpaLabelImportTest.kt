package com.plcoding.cardigan.board.infra.database.repository

import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.model.LabelColor
import org.hibernate.SessionFactory
import org.junit.jupiter.api.Test
import java.util.UUID

/** The repository methods that only an import uses, apart from the bulk inserts of many rows. */
class JpaLabelImportTest : CardPersistenceTest() {
    private fun label(
        name: String,
        color: LabelColor,
        ownerId: UUID = owner,
    ) = Label(UUID.randomUUID(), ownerId, name, color, now.plusSeconds(1), now.plusSeconds(2))

    // tests.md: be-import-export C35
    @Test
    fun `labels are found by name key for their owner only`() {
        val strasse = labels.save(label("Straße", LabelColor.BLUE))
        val bug = labels.save(label("Bug", LabelColor.PINK))
        labels.save(label("api", LabelColor.LIME))
        labels.save(label("Docs", LabelColor.TEAL, ownerId = UUID.randomUUID()))
        flushAndClear()

        val found = labels.lockAllByNameKeysAndOwnerId(setOf("strasse", "bug", "docs", "none"), owner)

        assertThat(found).containsExactlyInAnyOrder(strasse, bug)
    }

    // tests.md: be-import-export C36
    @Test
    fun `labels with a used name are skipped and the others are stored in the same transaction`() {
        val used = labels.save(label("bug", LabelColor.BLUE))
        labels.save(label("Docs", LabelColor.PINK, ownerId = UUID.randomUUID()))
        flushAndClear()
        val docs = label("Docs", LabelColor.TEAL)
        val special = label("a'b,\"{}\\ 😀", LabelColor.LIME)

        labels.insertAllUnlessNameUsed(listOf(label("Bug", LabelColor.RED), docs, special))

        val found = labels.lockAllByNameKeysAndOwnerId(setOf("bug", "docs", special.nameKey), owner)
        assertThat(found).containsExactlyInAnyOrder(used, docs, special)
    }

    // tests.md: be-import-export C37
    @Test
    fun `empty input does nothing and sends no statement`() {
        savedLabel("Bug")
        flushAndClear()
        val statistics =
            entityManager.entityManager.entityManagerFactory
                .unwrap(SessionFactory::class.java)
                .statistics
        statistics.isStatisticsEnabled = true
        try {
            statistics.clear()

            columns.insertAll(emptyList())
            cards.insertAll(emptyList())
            labels.insertAllUnlessNameUsed(emptyList())
            val found = labels.lockAllByNameKeysAndOwnerId(emptySet(), owner)

            assertThat(found).isEmpty()
            assertThat(statistics.prepareStatementCount).isEqualTo(0L)
        } finally {
            statistics.isStatisticsEnabled = false
        }
    }
}
