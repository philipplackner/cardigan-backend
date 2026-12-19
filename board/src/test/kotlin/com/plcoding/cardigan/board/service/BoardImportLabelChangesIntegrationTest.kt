package com.plcoding.cardigan.board.service

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotEqualTo
import assertk.assertions.isTrue
import com.plcoding.cardigan.board.domain.model.BoardWithColumns
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.model.LabelChanges
import com.plcoding.cardigan.board.domain.model.LabelColor
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.boot.test.context.SpringBootTest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = ["cardigan.board.lock-timeout=5s"],
)
class BoardImportLabelChangesIntegrationTest : BoardIntegrationTest() {
    private fun rename(
        label: Label,
        name: String,
    ) {
        jdbcTemplate.update(
            "UPDATE board_service.labels SET name = ?, name_key = ? WHERE id = ?",
            name,
            name.lowercase(),
            label.id,
        )
    }

    private fun recolor(
        label: Label,
        color: LabelColor,
    ) {
        jdbcTemplate.update("UPDATE board_service.labels SET color = ? WHERE id = ?", color.name, label.id)
    }

    private fun importWhileOtherTransactionIsOpen(
        commit: Boolean = true,
        change: () -> Unit,
    ): BoardWithColumns {
        val other = holdLock(change)
        val outcome = start { importService.importBoard(owner, importFile()) }
        try {
            awaitWaiting(outcome)
        } finally {
            if (commit) other.release() else other.rollback()
        }
        return outcome.get(10, TimeUnit.SECONDS).value()
    }

    private fun Outcome<BoardWithColumns>.value(): BoardWithColumns {
        assertThat(this).isInstanceOf<Outcome.Success<BoardWithColumns>>()
        return (this as Outcome.Success<BoardWithColumns>).value
    }

    private fun assertCardsCarryTheOnlyBug(imported: BoardWithColumns): Label {
        val bug = labelService.list(owner).single { it.nameKey == "bug" }
        listOf(imported, boardService.get(owner, imported.board.id)).forEach { board ->
            assertThat(
                board.cards.associate { card -> card.number to card.labels.filter { it.nameKey != "docs" } },
            ).isEqualTo(mapOf(109 to emptyList(), 3 to listOf(bug), 7 to listOf(bug)))
        }
        return bug
    }

    // tests.md: be-import-export C39
    @Test
    fun `a label that is being renamed is created again`() {
        val old = labelService.create(owner, "Bug", LabelColor.BLUE)

        val imported = importWhileOtherTransactionIsOpen { rename(old, "Defect") }

        val bug = assertCardsCarryTheOnlyBug(imported)
        assertThat(bug.id).isNotEqualTo(old.id)
        assertThat(bug.color).isEqualTo(LabelColor.RED)
        assertThat(labelService.get(owner, old.id)).isEqualTo(old.copy(name = "Defect"))
    }

    // tests.md: be-import-export C39
    @Test
    fun `a label that is getting a name of the file is reused`() {
        val old = labelService.create(owner, "Old", LabelColor.BLUE)

        val imported = importWhileOtherTransactionIsOpen { rename(old, "Bug") }

        val bug = assertCardsCarryTheOnlyBug(imported)
        assertThat(bug.id to bug.color).isEqualTo(old.id to LabelColor.BLUE)
    }

    // tests.md: be-import-export C39
    @Test
    fun `a label that is being recolored is reused with the new color`() {
        val old = labelService.create(owner, "Bug", LabelColor.BLUE)

        val imported = importWhileOtherTransactionIsOpen { recolor(old, LabelColor.LIME) }

        val bug = assertCardsCarryTheOnlyBug(imported)
        assertThat(bug.id to bug.color).isEqualTo(old.id to LabelColor.LIME)
    }

    // tests.md: be-import-export C39
    @Test
    fun `a label whose create is rolled back is created from the file`() {
        val neverStored = Label(UUID.randomUUID(), owner, "Bug", LabelColor.BLUE, START, START)

        val imported = importWhileOtherTransactionIsOpen(commit = false) { labelRepository.save(neverStored) }

        val bug = assertCardsCarryTheOnlyBug(imported)
        assertThat(bug.id).isNotEqualTo(neverStored.id)
        assertThat(bug.color).isEqualTo(LabelColor.RED)
    }

    // tests.md: be-import-export C39
    @Test
    fun `a label that appears after the first lookup and is gone after the insert is created from the file`() {
        val other = Label(UUID.randomUUID(), owner, "Bug", LabelColor.BLUE, START, START)
        val created = AtomicBoolean()
        val deleted = AtomicBoolean()
        hookedLabels.afterLockAllByNameKeys = {
            if (!created.getAndSet(true)) onAnotherThread { labelRepository.save(other) }
        }
        hookedLabels.afterInsertAllUnlessNameUsed = {
            if (!deleted.getAndSet(true)) onAnotherThread { labelService.delete(owner, other.id) }
        }

        val imported = start { importService.importBoard(owner, importFile()) }.get(10, TimeUnit.SECONDS).value()

        assertThat(deleted.get()).isTrue()
        val bug = assertCardsCarryTheOnlyBug(imported)
        assertThat(bug.id).isNotEqualTo(other.id)
        assertThat(bug.color).isEqualTo(LabelColor.RED)
    }

    private fun onAnotherThread(action: () -> Unit) {
        executor.submit { inTransaction(action) }.get(10, TimeUnit.SECONDS)
    }

    enum class LabelChange(
        val changes: LabelChanges,
    ) {
        RENAME(LabelChanges(name = "Defect")),
        RECOLOR(LabelChanges(color = LabelColor.LIME)),
    }

    // tests.md: be-import-export C41
    @ParameterizedTest
    @EnumSource
    fun `a label update waits until the import that uses the label has ended`(change: LabelChange) {
        val bug = labelService.create(owner, "Bug", LabelColor.BLUE)
        val paused = pauseImport(importFile())
        val (update, imported) =
            try {
                val update = start { labelService.update(owner, bug.id, change.changes) }
                awaitWaiting(update)
                update to paused.release().value()
            } finally {
                paused.release()
            }

        assertThat(update.get(10, TimeUnit.SECONDS)).isInstanceOf<Outcome.Success<*>>()
        assertThat(
            imported.cards
                .single { it.number == 3 }
                .labels
                .map { Triple(it.id, it.name, it.color) },
        ).isEqualTo(listOf(Triple(bug.id, "Bug", LabelColor.BLUE)))
        val stored =
            boardService
                .get(owner, imported.board.id)
                .cards
                .single { it.number == 3 }
        assertThat(stored.labels.map { Triple(it.id, it.name, it.color) }).isEqualTo(
            listOf(Triple(bug.id, change.changes.name ?: "Bug", change.changes.color ?: LabelColor.BLUE)),
        )
    }

    // tests.md: be-import-export C42
    @Test
    fun `an import doesn't wait for another import with the same labels`() {
        labelService.create(owner, "Bug", LabelColor.BLUE)
        labelService.create(owner, "Docs", LabelColor.BLUE)
        val paused = pauseImport(importFile("AAA"))
        try {
            val second = start { importService.importBoard(owner, importFile("BBB")) }.get(3, TimeUnit.SECONDS)

            assertThat(second).isInstanceOf<Outcome.Success<*>>()
            assertThat(paused.isRunning).isTrue()
        } finally {
            paused.release()
        }
    }

    // tests.md: be-import-export C42
    @Test
    fun `an import doesn't wait for a card update with the same label`() {
        val bug = labelService.create(owner, "Bug", LabelColor.BLUE)
        labelService.create(owner, "Docs", LabelColor.BLUE)
        val lock = holdLabelLock(bug.id, "SHARE")
        try {
            val outcome = start { importService.importBoard(owner, importFile("BBB")) }.get(3, TimeUnit.SECONDS)

            assertThat(outcome).isInstanceOf<Outcome.Success<*>>()
        } finally {
            lock.release()
        }
    }
}
