package com.plcoding.cardigan.board.service

import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isInstanceOf
import com.plcoding.cardigan.board.domain.model.LabelChanges
import com.plcoding.cardigan.board.domain.model.LabelColor
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import java.time.Duration
import java.util.UUID
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = ["cardigan.board.lock-timeout=5s"],
)
class BoardImportLabelRaceAdversaryIntegrationTest : BoardIntegrationTest() {
    // adversary: be-import-export board-import-export > Imports adapt to label changes
    @Test
    fun `an import survives a label that takes a name the import just created`() {
        val docs = AtomicReference<UUID>()
        val rename = AtomicReference<Future<out Outcome<*>>>()
        hookedLabels.afterLockAllByNameKeys = {
            if (docs.get() == null) {
                docs.set(
                    executor
                        .submit<UUID> { labelService.create(owner, "Docs", LabelColor.BLUE).id }
                        .get(10, TimeUnit.SECONDS),
                )
            }
        }
        hookedLabels.afterInsertAllUnlessNameUsed = {
            if (rename.get() == null) {
                rename.set(start { labelService.update(owner, docs.get(), LabelChanges(name = "Bug")) })
                awaitWaiting(rename.get())
                // Longer than Postgres waits before it looks for a deadlock.
                await()
                    .during(Duration.ofMillis(1_500))
                    .atMost(Duration.ofSeconds(4))
                    .until { !rename.get().isDone }
            }
        }

        val imported = start { importService.importBoard(owner, importFile()) }.get(20, TimeUnit.SECONDS)

        rename.get().get(10, TimeUnit.SECONDS)
        assertThat(imported).isInstanceOf<Outcome.Success<*>>()
        assertThat(labelService.list(owner).map { it.name }).containsExactlyInAnyOrder("Bug", "Docs")
    }
}
