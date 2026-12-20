package com.plcoding.cardigan.board.api.mapper

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.board.api.dto.BoardFileLabelDto
import com.plcoding.cardigan.board.api.dto.LabelColorDto
import com.plcoding.cardigan.board.domain.model.Board
import com.plcoding.cardigan.board.domain.model.BoardExport
import com.plcoding.cardigan.board.domain.model.BoardWithColumns
import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.Column
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.model.LabelColor
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Instant
import java.util.TimeZone
import java.util.UUID

class BoardFileMappersTest {
    private val created = Instant.parse("2026-11-15T09:15:30.123Z")
    private val board = Board(UUID.randomUUID(), UUID.randomUUID(), "Roadmap", "CRD", created, created)

    private fun label(
        name: String,
        color: LabelColor,
    ) = Label(UUID.randomUUID(), board.ownerId, name, color, created, created)

    private fun column(
        name: String,
        position: Int,
    ) = Column(UUID.randomUUID(), board.id, name, position, created, created)

    private fun card(
        column: Column,
        number: Int,
        position: Int,
        vararg labels: Label,
    ) = Card(
        id = UUID.randomUUID(),
        boardId = board.id,
        columnId = column.id,
        number = number,
        title = "Card $number",
        description = "",
        labels = labels.toList(),
        position = position,
        createdAt = created,
        updatedAt = created,
    )

    private fun emptyBoardExportedAt(instant: String) =
        BoardExport(BoardWithColumns(board, emptyList(), emptyList()), Instant.parse(instant))

    // tests.md: be-import-export C24
    @Test
    fun `file lists each used label once in code point order and every column's cards in position order`() {
        val zebra = label("Zebra", LabelColor.RED)
        val umlaut = label("\u00c4pfel", LabelColor.BLUE)
        val apple = label("apple", LabelColor.GREEN)
        val emoji = label("\ud83d\ude00", LabelColor.PINK)
        val fullwidth = label("\uff5a", LabelColor.TEAL)
        val todo = column("To do", 0)
        val empty = column("Empty", 1)
        val done = column("Done", 2)
        val cards =
            listOf(
                card(done, 1, 1, emoji),
                card(todo, 2, 2, zebra, umlaut),
                card(done, 3, 0, zebra),
                card(todo, 4, 0, fullwidth),
                card(todo, 5, 1, apple),
            )

        val file = BoardExport(BoardWithColumns(board, listOf(done, todo, empty), cards), created).toBoardFileDto()

        assertThat(file.board.labels).containsExactly(
            BoardFileLabelDto("apple", LabelColorDto.GREEN),
            BoardFileLabelDto("Zebra", LabelColorDto.RED),
            BoardFileLabelDto("\u00c4pfel", LabelColorDto.BLUE),
            BoardFileLabelDto("\uff5a", LabelColorDto.TEAL),
            BoardFileLabelDto("\ud83d\ude00", LabelColorDto.PINK),
        )
        val columns = file.board.columns
        val numbersByColumn = columns.map { column -> column.name to column.cards.map { it.number } }
        assertThat(numbersByColumn)
            .containsExactly("To do" to listOf(4, 5, 2), "Empty" to emptyList<Int>(), "Done" to listOf(3, 1))
    }

    // tests.md: be-import-export C25
    @ParameterizedTest
    @ValueSource(strings = ["Pacific/Auckland", "America/Los_Angeles"])
    fun `file name has the UTC date in every default time zone`(zone: String) {
        val original = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        try {
            assertThat(emptyBoardExportedAt("2026-12-31T23:59:59.999Z").toFileName()).isEqualTo("CRD-2026-12-31.json")
            assertThat(emptyBoardExportedAt("2027-01-01T00:00:00Z").toFileName()).isEqualTo("CRD-2027-01-01.json")
        } finally {
            TimeZone.setDefault(original)
        }
    }
}
