package com.plcoding.cardigan.board.api.mapper

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.board.api.dto.BoardListDto
import com.plcoding.cardigan.board.api.dto.BoardSummaryDto
import com.plcoding.cardigan.board.domain.model.Board
import com.plcoding.cardigan.board.domain.model.BoardSummary
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class BoardSummaryCardCountTest {
    private val created = Instant.parse("2026-12-16T09:15:30.123Z")
    private val updated = Instant.parse("2026-12-16T09:16:30.123Z")

    // adversary: be-cards `boards` > Board list entries carry their card count
    @Test
    fun `list entries carry their own board's card count next to the board's fields`() {
        val first = Board(UUID.randomUUID(), UUID.randomUUID(), "Roadmap", "CRD", created, updated, lastCardNumber = 9)
        val second = first.copy(id = UUID.randomUUID(), name = "Empty", key = "EE")

        val list = listOf(BoardSummary(first, cardCount = 3), BoardSummary(second, cardCount = 0)).toBoardListDto()

        assertThat(list).isEqualTo(
            BoardListDto(
                listOf(
                    BoardSummaryDto(first.id, "Roadmap", "CRD", cardCount = 3, created, updated),
                    BoardSummaryDto(second.id, "Empty", "EE", cardCount = 0, created, updated),
                ),
            ),
        )
    }
}
