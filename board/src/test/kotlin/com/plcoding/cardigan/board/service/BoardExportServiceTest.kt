package com.plcoding.cardigan.board.service

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import com.plcoding.cardigan.board.domain.exception.BoardNotFoundException
import com.plcoding.cardigan.board.domain.model.Board
import com.plcoding.cardigan.common.MutableClock
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.UUID

class BoardExportServiceTest {
    private val start = Instant.parse("2026-11-15T09:15:30.123Z")
    private val clock = MutableClock(start)
    private val fixture = CardFixture(start)
    private val boardService = BoardService(fixture.boards, fixture.columns, clock, fixture.cards)
    private val service = BoardExportService(boardService, clock)

    private val ann = UUID.randomUUID()
    private val bob = UUID.randomUUID()
    private lateinit var board: Board

    @BeforeEach
    fun createBoardWithCard() {
        board = fixture.board(ann)
        fixture.card(fixture.column(board), "Fix login", fixture.label(ann, "Bug"))
        clock.advanceBy(Duration.ofMinutes(1))
    }

    // tests.md: be-import-export C33
    @Test
    fun `export has the owner's board with all its content and the current time`() {
        val export = service.export(ann, board.id)

        assertThat(export.exportedAt).isEqualTo(Instant.parse("2026-11-15T09:16:30.123Z"))
        assertThat(export.content).isEqualTo(boardService.get(ann, board.id))
    }

    // tests.md: be-import-export C33
    @Test
    fun `export of another user's board fails as not found`() {
        assertFailure { service.export(bob, board.id) }.isInstanceOf<BoardNotFoundException>()
    }

    // tests.md: be-import-export C33
    @Test
    fun `export of an unknown board fails as not found`() {
        assertFailure { service.export(ann, UUID.randomUUID()) }.isInstanceOf<BoardNotFoundException>()
    }
}
