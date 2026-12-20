package com.plcoding.cardigan.board.service

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import java.util.concurrent.TimeUnit

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = ["cardigan.board.lock-timeout=20s", "cardigan.board.export-timeout-seconds=1"],
)
class BoardExportTimeLimitIntegrationTest : BoardIntegrationTest() {
    // tests.md: be-import-export C44
    @Test
    fun `export is cut off at its time limit and works again afterwards`() {
        val created = boardService.create(owner, "Roadmap", "CRD")
        val boardId = created.board.id
        cardService.create(owner, boardId, created.columns[0].id, "A")
        val stored = boardService.get(owner, boardId)
        val lock = holdLock { jdbcTemplate.execute("LOCK TABLE board_service.cards IN ACCESS EXCLUSIVE MODE") }

        try {
            val outcome = start { exportService.export(owner, boardId) }.get(10, TimeUnit.SECONDS)

            assertThat(outcome).isInstanceOf<Outcome.Failure>()
        } finally {
            lock.release()
        }

        assertThat(exportService.export(owner, boardId).content).isEqualTo(stored)
    }
}
