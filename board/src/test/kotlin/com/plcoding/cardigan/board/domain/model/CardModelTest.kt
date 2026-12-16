package com.plcoding.cardigan.board.domain.model

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class CardModelTest {
    private val now = Instant.parse("2026-12-16T09:15:30.123Z")

    private fun label(
        name: String,
        id: UUID = UUID.randomUUID(),
    ) = Label(id, UUID.randomUUID(), name, LabelColor.RED, now, now)

    private fun card(
        number: Int = 1,
        position: Int = 0,
        labels: List<Label> = emptyList(),
    ) = Card(
        id = UUID.randomUUID(),
        boardId = UUID.randomUUID(),
        columnId = UUID.randomUUID(),
        number = number,
        title = "Fix login",
        description = "",
        labels = labels,
        position = position,
        createdAt = now,
        updatedAt = now,
    )

    // tests.md: be-cards C01
    @Test
    fun `card number starts at 1 and position at 0`() {
        assertThat(card(number = 1, position = 0).number).isEqualTo(1)

        assertFailure { card(number = 0) }.isInstanceOf<IllegalArgumentException>()
        assertFailure { card(number = -1) }.isInstanceOf<IllegalArgumentException>()
        assertFailure { card(position = -1) }.isInstanceOf<IllegalArgumentException>()
    }

    // tests.md: be-cards C02
    @Test
    fun `card holds a label ID once, whatever the rest of the label says`() {
        val bug = label("Bug")
        val docs = label("Docs")

        assertThat(card(labels = listOf(bug, docs)).labels).containsExactly(bug, docs)
        assertFailure { card(labels = listOf(bug, bug.copy(name = "Defect"))) }
            .isInstanceOf<IllegalArgumentException>()
    }

    // tests.md: be-cards C03
    @Test
    fun `last card number of a board is 0 by default and never negative`() {
        val board = Board(UUID.randomUUID(), UUID.randomUUID(), "Roadmap", "CRD", now, now)

        assertThat(board.lastCardNumber).isEqualTo(0)
        assertThat(board.copy(lastCardNumber = 0).lastCardNumber).isEqualTo(0)
        assertFailure { board.copy(lastCardNumber = -1) }.isInstanceOf<IllegalArgumentException>()
    }

    // tests.md: be-cards C05
    @Test
    fun `labels are sorted by the code points of the folded name`() {
        val labels = listOf("😀", "ｚ", "Äpfel", "Zebra", "apple").map { label(it) }

        assertThat(labels.sortedByName().map { it.name })
            .containsExactly("apple", "Zebra", "Äpfel", "ｚ", "😀")
    }
}
