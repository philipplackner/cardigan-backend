package com.plcoding.cardigan.board.service

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import com.plcoding.cardigan.board.domain.exception.BoardKeyAlreadyUsedException
import com.plcoding.cardigan.board.domain.exception.LabelNameAlreadyUsedException
import com.plcoding.cardigan.board.domain.model.Board
import com.plcoding.cardigan.board.domain.model.ImportedColumn
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.model.LabelColor
import org.awaitility.Awaitility.await
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.boot.test.context.SpringBootTest
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = ["cardigan.board.lock-timeout=300ms"],
)
class BoardImportLockTimeoutIntegrationTest : BoardIntegrationTest() {
    enum class Created { LABEL, BOARD }

    // tests.md: be-import-export C40
    @ParameterizedTest
    @EnumSource
    fun `an import gives up on a row that another request is creating`(created: Created) {
        val before = rowCounts()
        val file =
            when (created) {
                Created.LABEL -> {
                    importFile()
                }

                Created.BOARD -> {
                    importFile(
                        labels = emptyList(),
                        columns = listOf(ImportedColumn("To do", emptyList())),
                    )
                }
            }
        val other =
            holdLock {
                when (created) {
                    Created.LABEL -> {
                        labelRepository.save(Label(UUID.randomUUID(), owner, "Docs", LabelColor.BLUE, START, START))
                    }

                    Created.BOARD -> {
                        boardRepository.save(Board(UUID.randomUUID(), owner, "Roadmap", "CRD", START, START))
                    }
                }
            }

        try {
            val outcome = start { importService.importBoard(owner, file) }.get(5, TimeUnit.SECONDS)

            assertThat(outcome).isInstanceOf<Outcome.Failure>()
        } finally {
            other.rollback()
        }

        assertThat(rowCounts()).isEqualTo(before)
    }

    // tests.md: be-import-export C51
    @ParameterizedTest
    @CsvSource("LABEL, true", "LABEL, false", "BOARD, true", "BOARD, false")
    fun `a create waits past the lock timeout for the import that stores the same name or key`(
        created: Created,
        importSucceeds: Boolean,
    ) {
        val paused = pauseImport(importFile("CRD"))
        val create =
            try {
                val create =
                    start<Any> {
                        when (created) {
                            Created.LABEL -> labelService.create(owner, "docs", LabelColor.BLUE)
                            Created.BOARD -> boardService.create(owner, "Roadmap", "CRD")
                        }
                    }
                awaitWaiting(create)
                await()
                    .during(Duration.ofMillis(600))
                    .atMost(Duration.ofSeconds(2))
                    .until { !create.isDone }
                create
            } finally {
                if (importSucceeds) paused.release() else paused.releaseWithFailure()
            }

        val outcome = create.get(10, TimeUnit.SECONDS)
        when {
            !importSucceeds -> assertThat(outcome).isInstanceOf<Outcome.Success<*>>()
            created == Created.LABEL -> assertThat(outcome).failure().isInstanceOf<LabelNameAlreadyUsedException>()
            else -> assertThat(outcome).failure().isInstanceOf<BoardKeyAlreadyUsedException>()
        }
    }
}
