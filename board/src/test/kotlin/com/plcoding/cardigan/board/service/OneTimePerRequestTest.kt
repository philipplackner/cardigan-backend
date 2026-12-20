package com.plcoding.cardigan.board.service

import assertk.assertThat
import assertk.assertions.hasSize
import com.plcoding.cardigan.board.domain.model.CardChanges
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.math.BigInteger
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/** A clock that is one millisecond later every time it is read. */
internal class TickingClock(
    private var current: Instant,
) : Clock() {
    override fun instant(): Instant {
        current = current.plusMillis(1)
        return current
    }

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = throw UnsupportedOperationException("TickingClock is always UTC")
}

class OneTimePerRequestTest {
    private val start = Instant.parse("2026-12-16T09:15:30.123Z")
    private val clock = TickingClock(start.plusSeconds(60))
    private val fixture = CardFixture(start)
    private val cardService = CardService(fixture.boards, fixture.columns, fixture.cards, fixture.labels, clock)
    private val labelService = LabelService(fixture.labels, clock, fixture.boards, fixture.cards)
    private val owner = UUID.randomUUID()

    private fun newTimes(): List<Instant> =
        (
            fixture.boards.all
                .flatMap { listOf(it.createdAt, it.updatedAt) } +
                fixture.columns.all
                    .flatMap { listOf(it.createdAt, it.updatedAt) } +
                fixture.cards.all
                    .flatMap { listOf(it.createdAt, it.updatedAt) }
        ).filter { it != start }

    enum class Write(
        val timesSet: Int,
    ) {
        CARD_CREATE(timesSet = 3),
        CARD_LABELS(timesSet = 2),
        CARD_MOVE(timesSet = 2),
        CARD_DELETE(timesSet = 1),
        LABEL_DELETE(timesSet = 5),
    }

    // tests.md: be-cards C28
    @ParameterizedTest
    @EnumSource
    fun `one request sets one time everywhere`(write: Write) {
        val board = fixture.board(owner, "AA")
        val other = fixture.board(owner, "BB")
        val column = fixture.column(board)
        val target = fixture.column(board)
        val bug = fixture.label(owner, "Bug")
        val api = fixture.label(owner, "api")
        val card = fixture.card(column, "A", bug)
        fixture.card(column, "B", bug)
        fixture.card(fixture.column(other), "C", bug)

        when (write) {
            Write.CARD_CREATE -> {
                cardService.create(owner, board.id, column.id, "D")
            }

            Write.CARD_LABELS -> {
                cardService.update(owner, board.id, card.id, CardChanges(labelIds = setOf(bug.id, api.id)))
            }

            Write.CARD_MOVE -> {
                cardService.move(owner, board.id, card.id, target.id, BigInteger.ZERO)
            }

            Write.CARD_DELETE -> {
                cardService.delete(owner, board.id, card.id)
            }

            Write.LABEL_DELETE -> {
                labelService.delete(owner, bug.id)
            }
        }

        assertThat(newTimes()).hasSize(write.timesSet)
        assertThat(newTimes().toSet()).hasSize(1)
    }
}
