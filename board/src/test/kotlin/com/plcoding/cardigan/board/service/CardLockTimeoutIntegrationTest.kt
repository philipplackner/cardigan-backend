package com.plcoding.cardigan.board.service

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import com.plcoding.cardigan.board.domain.model.CardChanges
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.PessimisticLockingFailureException
import java.math.BigInteger
import java.util.concurrent.TimeUnit

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
    properties = ["cardigan.board.lock-timeout=300ms"],
)
class CardLockTimeoutIntegrationTest : BoardIntegrationTest() {
    enum class Write { CREATE, UPDATE, MOVE, DELETE }

    // tests.md: be-cards C51
    @ParameterizedTest
    @EnumSource
    fun `card write fails once the lock timeout has passed and changes nothing`(write: Write) {
        val board = boardService.create(owner, "Roadmap", "CRD")
        val boardId = board.board.id
        val columnId = board.columns[0].id
        val card = cardService.create(owner, boardId, columnId, "A")
        cardService.create(owner, boardId, columnId, "B")
        val before = storedBoard(boardId)
        oneMinuteLater()
        val lock = holdBoardLock(boardId)

        val outcome =
            try {
                start<Unit> {
                    when (write) {
                        Write.CREATE -> cardService.create(owner, boardId, columnId, "C")
                        Write.UPDATE -> cardService.update(owner, boardId, card.id, CardChanges(title = "New"))
                        Write.MOVE -> cardService.move(owner, boardId, card.id, columnId, BigInteger.ONE)
                        Write.DELETE -> cardService.delete(owner, boardId, card.id)
                    }
                }.get(5, TimeUnit.SECONDS)
            } finally {
                lock.release()
            }

        assertThat(outcome).failure().isInstanceOf<PessimisticLockingFailureException>()
        assertThat(storedBoard(boardId)).isEqualTo(before)
        assertThat(cardService.create(owner, boardId, columnId, "D").number).isEqualTo(3)
    }
}
