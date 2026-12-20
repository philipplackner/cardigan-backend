package com.plcoding.cardigan.board.service

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import com.plcoding.cardigan.board.domain.model.LabelColor
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import java.util.concurrent.TimeUnit

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = ["cardigan.board.lock-timeout=20s", "cardigan.board.import-timeout-seconds=1"],
)
class BoardImportTimeLimitIntegrationTest : BoardIntegrationTest() {
    // tests.md: be-import-export C43
    @Test
    fun `import is cut off at its time limit and stores nothing`() {
        val bug = labelService.create(owner, "Bug", LabelColor.BLUE)
        val before = rowCounts()
        val lock = holdLabelLock(bug.id, "UPDATE")

        try {
            val outcome = start { importService.importBoard(owner, importFile()) }.get(10, TimeUnit.SECONDS)

            assertThat(outcome).isInstanceOf<Outcome.Failure>()
        } finally {
            lock.release()
        }

        assertThat(rowCounts()).isEqualTo(before)
    }
}
