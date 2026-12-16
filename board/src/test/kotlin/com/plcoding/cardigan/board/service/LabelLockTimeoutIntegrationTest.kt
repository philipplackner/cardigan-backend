package com.plcoding.cardigan.board.service

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import com.plcoding.cardigan.board.domain.model.CardChanges
import com.plcoding.cardigan.board.domain.model.LabelChanges
import com.plcoding.cardigan.board.domain.model.LabelColor
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.PessimisticLockingFailureException
import java.util.concurrent.TimeUnit

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = ["cardigan.board.lock-timeout=300ms"],
)
class LabelLockTimeoutIntegrationTest : BoardIntegrationTest() {
    enum class LabelUse { RENAME, DELETE, ATTACH }

    // tests.md: be-cards C46
    @ParameterizedTest
    @EnumSource
    fun `request that needs a locked label fails at the lock timeout and changes nothing`(use: LabelUse) {
        val board = boardService.create(owner, "Roadmap", "CRD")
        val boardId = board.board.id
        val card = cardService.create(owner, boardId, board.columns[0].id, "A")
        val bug = labelService.create(owner, "Bug", LabelColor.RED)
        val before = storedBoard(boardId)
        oneMinuteLater()
        val lock = holdLabelLock(bug.id, strength = "UPDATE")

        val outcome =
            try {
                start<Unit> {
                    when (use) {
                        LabelUse.RENAME -> {
                            labelService.update(owner, bug.id, LabelChanges(name = "Defect"))
                        }

                        LabelUse.DELETE -> {
                            labelService.delete(owner, bug.id)
                        }

                        LabelUse.ATTACH -> {
                            cardService.update(owner, boardId, card.id, CardChanges(labelIds = setOf(bug.id)))
                        }
                    }
                }.get(5, TimeUnit.SECONDS)
            } finally {
                lock.release()
            }

        assertThat(outcome).failure().isInstanceOf<PessimisticLockingFailureException>()
        assertThat(labelService.list(owner)).containsExactly(bug)
        assertThat(storedBoard(boardId)).isEqualTo(before)
    }
}
