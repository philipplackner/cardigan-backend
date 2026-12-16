package com.plcoding.cardigan.board.service

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.common.MutableClock
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class LabelDeleteTest {
    private val start = Instant.parse("2026-12-16T09:15:30.123Z")
    private val t1 = start.plusSeconds(60)
    private val t2 = start.plusSeconds(120)
    private val clock = MutableClock(start)
    private val fixture = CardFixture(start)
    private val service = LabelService(fixture.labels, clock, fixture.boards, fixture.cards)
    private val owner = UUID.randomUUID()

    private fun removeLabelWhileDeleteWaits(card: Card) {
        val board =
            fixture.boards.all
                .single { it.id == card.boardId }
        fixture.cards.save(fixture.stored(card).copy(labels = emptyList(), updatedAt = t1))
        // The raised counter shows whether the delete saves the board it read under the lock.
        fixture.boards.save(board.copy(lastCardNumber = 50, updatedAt = t1))
    }

    // tests.md: be-cards C58
    @Test
    fun `delete touches only the boards and cards that still have the label once the boards are locked`() {
        val bug = fixture.label(owner, "Bug")
        val x = fixture.board(owner, "XX")
        val y = fixture.board(owner, "YY")
        val z = fixture.board(owner, "ZZ")
        val onX = fixture.card(fixture.column(x), "X1", bug)
        val yColumn = fixture.column(y)
        val lostOnY = fixture.card(yColumn, "Y1", bug)
        val keptOnY = fixture.card(yColumn, "Y2", bug)
        val onZ = fixture.card(fixture.column(z), "Z1", bug)
        val changesWhileWaiting = mutableMapOf(x.id to onX, y.id to lostOnY)
        fixture.boards.onLock =
            { boardId -> changesWhileWaiting.remove(boardId)?.let { removeLabelWhileDeleteWaits(it) } }
        clock.set(t2)

        service.delete(owner, bug.id)

        assertThat(fixture.stored(x)).isEqualTo(x.copy(lastCardNumber = 50, updatedAt = t1))
        assertThat(fixture.stored(y)).isEqualTo(y.copy(lastCardNumber = 50, updatedAt = t2))
        assertThat(fixture.stored(z)).isEqualTo(z.copy(lastCardNumber = 1, updatedAt = t2))
        assertThat(fixture.stored(onX)).isEqualTo(onX.copy(labels = emptyList(), updatedAt = t1))
        assertThat(fixture.stored(lostOnY)).isEqualTo(lostOnY.copy(labels = emptyList(), updatedAt = t1))
        assertThat(fixture.stored(keptOnY)).isEqualTo(keptOnY.copy(labels = emptyList(), updatedAt = t2))
        assertThat(fixture.stored(onZ)).isEqualTo(onZ.copy(labels = emptyList(), updatedAt = t2))
        assertThat(fixture.labels.all).isEmpty()
    }
}
