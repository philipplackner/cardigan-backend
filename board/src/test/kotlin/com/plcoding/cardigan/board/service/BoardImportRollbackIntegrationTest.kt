package com.plcoding.cardigan.board.service

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.hasMessage
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import com.plcoding.cardigan.board.domain.model.LabelColor
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.boot.test.context.SpringBootTest

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = ["cardigan.board.lock-timeout=5s"],
)
class BoardImportRollbackIntegrationTest : BoardIntegrationTest() {
    enum class FailingWrite(
        val message: String,
    ) {
        BOARD("board save failed on purpose"),
        COLUMNS("column insert failed on purpose"),
        THIRD_CARD("card insert failed on purpose"),
    }

    // tests.md: be-import-export C38
    @ParameterizedTest
    @EnumSource
    fun `import whose write fails stores nothing`(write: FailingWrite) {
        val boardId =
            boardService
                .create(owner, "Roadmap", "CRD")
                .board.id
        val bug = labelService.create(owner, "Bug", LabelColor.BLUE)
        val boardBefore = storedBoard(boardId)
        val rowsBefore = rowCounts()
        oneMinuteLater()
        when (write) {
            FailingWrite.BOARD -> failingBoards.failure.failOnSave(1)
            FailingWrite.COLUMNS -> failingColumns.failOnInsertAll = true
            FailingWrite.THIRD_CARD -> failingCards.failInsertAllAfter = 2
        }

        assertFailure { importService.importBoard(owner, importFile("NEW")) }
            .isInstanceOf<IllegalStateException>()
            .hasMessage(write.message)

        assertThat(storedBoard(boardId)).isEqualTo(boardBefore)
        assertThat(labelService.list(owner)).containsExactly(bug)
        assertThat(rowCounts()).isEqualTo(rowsBefore)
    }
}
