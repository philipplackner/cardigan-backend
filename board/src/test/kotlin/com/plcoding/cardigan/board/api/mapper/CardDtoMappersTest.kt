package com.plcoding.cardigan.board.api.mapper

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.plcoding.cardigan.board.api.dto.BoardColumnDto
import com.plcoding.cardigan.board.api.dto.CardDto
import com.plcoding.cardigan.board.api.dto.CreateCardRequest
import com.plcoding.cardigan.board.api.dto.MoveCardRequest
import com.plcoding.cardigan.board.api.dto.UpdateCardRequest
import com.plcoding.cardigan.board.domain.model.Board
import com.plcoding.cardigan.board.domain.model.BoardWithColumns
import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.CardChanges
import com.plcoding.cardigan.board.domain.model.Column
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.model.LabelColor
import org.junit.jupiter.api.Test
import java.math.BigInteger
import java.time.Instant
import java.util.UUID

class CardDtoMappersTest {
    private val created = Instant.parse("2026-12-16T09:15:30.123Z")
    private val updated = Instant.parse("2026-12-16T09:16:30.123Z")
    private val boardId = UUID.randomUUID()

    private fun label(name: String) =
        Label(UUID.randomUUID(), UUID.randomUUID(), name, LabelColor.TEAL, created, updated)

    private fun column(position: Int) =
        Column(UUID.randomUUID(), boardId, "Column $position", position, created, updated)

    private fun card(
        columnId: UUID,
        number: Int,
        position: Int,
        labels: List<Label> = emptyList(),
    ) = Card(
        id = UUID.randomUUID(),
        boardId = boardId,
        columnId = columnId,
        number = number,
        title = "Card $number",
        description = "Description $number",
        labels = labels,
        position = position,
        createdAt = created,
        updatedAt = updated,
    )

    private fun updateOf(labelIds: List<String?>) = UpdateCardRequest().apply { this.labelIds = labelIds }

    // tests.md: be-cards C04
    @Test
    fun `well-formed label IDs skip null and malformed entries, the short form included`() {
        val request = updateOf(listOf(VALID_ID, VALID_ID.uppercase(), null, "nope", "", SHORT_ID))

        assertThat(request.wellFormedLabelIds()).isEqualTo(setOf(UUID.fromString(VALID_ID)))
        assertThat(UpdateCardRequest().wellFormedLabelIds()).isEmpty()
    }

    // tests.md: be-cards C06
    @Test
    fun `card DTO has the card's values and its labels sorted by name`() {
        val frontend = label("frontend")
        val bug = label("Bug")
        val api = label("api")
        val card = card(UUID.randomUUID(), number = 7, position = 3, labels = listOf(frontend, bug, api))

        assertThat(card.toCardDto()).isEqualTo(
            CardDto(
                id = card.id,
                columnId = card.columnId,
                number = 7,
                title = "Card 7",
                description = "Description 7",
                labels = listOf(api.toLabelDto(), bug.toLabelDto(), frontend.toLabelDto()),
                position = 3,
                createdAt = created,
                updatedAt = updated,
            ),
        )
    }

    // tests.md: be-cards C07
    @Test
    fun `card list keeps the given order across columns`() {
        val source = UUID.randomUUID()
        val target = UUID.randomUUID()
        val cards = listOf(card(source, 4, 0), card(source, 2, 1), card(target, 3, 0), card(target, 1, 1))

        assertThat(
            cards
                .toCardListDto()
                .cards
                .map { it.id },
        ).isEqualTo(cards.map { it.id })
    }

    // tests.md: be-cards C08
    @Test
    fun `full board columns and their cards are in position order, empty columns included`() {
        val first = column(0)
        val second = column(1)
        val third = column(2)
        val a = card(first.id, 5, 0)
        val b = card(first.id, 2, 1)
        val c = card(first.id, 1, 2)
        val d = card(third.id, 4, 0)
        val e = card(third.id, 3, 1)
        val board = Board(boardId, UUID.randomUUID(), "Roadmap", "CRD", created, updated)

        val dtos = BoardWithColumns(board, listOf(third, first, second), listOf(e, c, a, d, b)).toBoardColumnDtos()

        assertThat(dtos).containsExactly(
            first.toDtoWith(a, b, c),
            second.toDtoWith(),
            third.toDtoWith(d, e),
        )
    }

    private fun Column.toDtoWith(vararg cards: Card) =
        BoardColumnDto(id, name, position, createdAt, updatedAt, cards.map { it.toCardDto() })

    // tests.md: be-cards C09
    @Test
    fun `title is normalized to NFC without surrounding Unicode spaces`() {
        assertThat(CreateCardRequest("　Café ").toCardTitle()).isEqualTo("Café")
    }

    // tests.md: be-cards C10
    @Test
    fun `card changes without any field are all null`() {
        assertThat(UpdateCardRequest().toCardChanges()).isEqualTo(CardChanges())
    }

    // tests.md: be-cards C10
    @Test
    fun `card changes keep an emptied description and an empty label set apart from not sent`() {
        val request =
            UpdateCardRequest().apply {
                description = " \n "
                labelIds = emptyList()
            }

        assertThat(request.toCardChanges())
            .isEqualTo(CardChanges(title = null, description = "", labelIds = emptySet()))
    }

    // tests.md: be-cards C10
    @Test
    fun `card changes hold normalized texts and each label ID once`() {
        val request =
            UpdateCardRequest().apply {
                title = " Café "
                description = "a\r\nb\rc"
                labelIds = listOf(VALID_ID, VALID_ID.uppercase())
            }

        assertThat(request.toCardChanges()).isEqualTo(
            CardChanges(title = "Café", description = "a\nb\nc", labelIds = setOf(UUID.fromString(VALID_ID))),
        )
    }

    // tests.md: be-cards C11
    @Test
    fun `well-formed column ID is null unless the ID is canonical`() {
        fun wellFormed(columnId: String?) = MoveCardRequest(columnId, BigInteger.ZERO).wellFormedColumnId()

        assertThat(wellFormed(null)).isNull()
        assertThat(wellFormed("abc")).isNull()
        assertThat(wellFormed(SHORT_ID)).isNull()
        assertThat(wellFormed(VALID_ID.uppercase())).isEqualTo(UUID.fromString(VALID_ID))
    }

    private companion object {
        const val VALID_ID = "0b6a1f43-58c2-4d0e-9a35-3f1c9e2b7d10"
        const val SHORT_ID = "1-1-1-1-1"
    }
}
