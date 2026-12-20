package com.plcoding.cardigan.board.service

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.extracting
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import com.plcoding.cardigan.board.domain.exception.BoardKeyAlreadyUsedException
import com.plcoding.cardigan.board.domain.model.ImportedColumn
import com.plcoding.cardigan.board.domain.model.ImportedLabel
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.model.LabelColor
import com.plcoding.cardigan.common.MutableClock
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.time.Clock
import java.time.Instant
import java.util.UUID

class BoardImportServiceTest {
    private val start = Instant.parse("2026-11-15T09:15:30.123Z")
    private val now = start.plusSeconds(60)
    private val fixture = CardFixture(start)
    private val service = service(MutableClock(now))

    private val ann = UUID.randomUUID()
    private val bob = UUID.randomUUID()

    private fun service(clock: Clock) =
        BoardImportService(fixture.boards, fixture.columns, fixture.cards, fixture.labels, clock)

    private fun storedLabel(
        ownerId: UUID,
        name: String,
        color: LabelColor,
    ): Label = fixture.labels.save(Label(UUID.randomUUID(), ownerId, name, color, start, start))

    // tests.md: be-import-export C28
    @Test
    fun `import stores the board of the file and returns exactly what it stored`() {
        val labels =
            listOf(
                ImportedLabel("frontend", LabelColor.LIME),
                ImportedLabel("Bug", LabelColor.RED),
                ImportedLabel("api", LabelColor.TEAL),
            )
        val file =
            importFile(
                labels = labels,
                columns =
                    listOf(
                        ImportedColumn(
                            "Doing",
                            listOf(
                                importedCard(9, "Nine", "a\nb"),
                                importedCard(2, "Two", labelKeys = linkedSetOf("frontend", "bug", "api")),
                            ),
                        ),
                        ImportedColumn("Empty", emptyList()),
                        ImportedColumn("Doing", listOf(importedCard(5, "Five"), importedCard(1, "One"))),
                    ),
            )

        val imported = service.importBoard(ann, file)

        val board = imported.board
        assertThat(fixture.boards.all).containsExactly(board)
        assertThat(listOf(board.ownerId, board.name, board.key)).containsExactly(ann, "Roadmap", "CRD")
        assertThat(fixture.columns.findAllByBoardId(board.id)).isEqualTo(imported.columns)
        assertThat(fixture.columns.all).hasSize(3)
        assertThat(fixture.cards.all).containsExactlyInAnyOrder(*imported.cards.toTypedArray())
        assertThat(imported.columns.map { it.name to it.position })
            .containsExactly("Doing" to 0, "Empty" to 1, "Doing" to 2)
        assertThat(
            imported.columns.map { column ->
                imported.cards
                    .filter { it.columnId == column.id }
                    .sortedBy { it.position }
                    .map { listOf(it.position, it.number, it.title, it.description) }
            },
        ).containsExactly(
            listOf(listOf(0, 9, "Nine", "a\nb"), listOf(1, 2, "Two", "")),
            emptyList<List<Any>>(),
            listOf(listOf(0, 5, "Five", ""), listOf(1, 1, "One", "")),
        )
        assertThat(imported.cards.associate { card -> card.number to card.labels.map { it.name } })
            .isEqualTo(
                mapOf(9 to emptyList(), 2 to listOf("api", "Bug", "frontend"), 5 to emptyList(), 1 to emptyList()),
            )
        val ids =
            listOf(board.id) + imported.columns.map { it.id } + imported.cards.map { it.id } +
                fixture.labels.all
                    .map { it.id }
        assertThat(ids.toSet()).hasSize(1 + 3 + 4 + 3)
    }

    // tests.md: be-import-export C29
    @Test
    fun `a key the owner already uses stores nothing, another user's key is free`() {
        fixture.board(ann, "CRD")
        fixture.board(bob, "AAA")

        assertFailure { service.importBoard(ann, importFile("CRD")) }.isInstanceOf<BoardKeyAlreadyUsedException>()

        assertThat(fixture.boards.all).hasSize(2)
        assertThat(fixture.labels.all).isEmpty()
        assertThat(fixture.columns.all).isEmpty()
        assertThat(fixture.cards.all).isEmpty()
        assertThat(
            service
                .importBoard(ann, importFile("AAA"))
                .board.key,
        ).isEqualTo("AAA")
    }

    // tests.md: be-import-export C30
    @Test
    fun `only the owner's labels are reused and every other label of the file is created`() {
        val strasse = storedLabel(ann, "STRASSE", LabelColor.BLUE)
        val foreign = storedLabel(bob, "Docs", LabelColor.PINK)
        val file =
            importFile(
                labels =
                    listOf(
                        ImportedLabel("Straße", LabelColor.RED),
                        ImportedLabel("Docs", LabelColor.TEAL),
                        ImportedLabel("Unused", LabelColor.LIME),
                    ),
                columns =
                    listOf(ImportedColumn("To do", listOf(importedCard(1, labelKeys = setOf("strasse", "docs"))))),
            )

        val imported = service.importBoard(ann, file)

        val own = fixture.labels.findAllByOwnerId(ann)
        assertThat(own)
            .extracting(Label::name, Label::color)
            .containsExactlyInAnyOrder(
                "STRASSE" to LabelColor.BLUE,
                "Docs" to LabelColor.TEAL,
                "Unused" to LabelColor.LIME,
            )
        assertThat(own.single { it.name == "STRASSE" }).isEqualTo(strasse)
        assertThat(
            imported.cards
                .single()
                .labels
                .toSet(),
        ).isEqualTo(own.filter { it.name != "Unused" }.toSet())
        assertThat(fixture.labels.findAllByOwnerId(bob)).containsExactly(foreign)
    }

    // tests.md: be-import-export C31
    @Test
    fun `everything gets one single time`() {
        service(TickingClock(now)).importBoard(ann, importFile())

        val times =
            fixture.boards.all
                .flatMap { listOf(it.createdAt, it.updatedAt) } +
                fixture.columns.all
                    .flatMap { listOf(it.createdAt, it.updatedAt) } +
                fixture.cards.all
                    .flatMap { listOf(it.createdAt, it.updatedAt) } +
                fixture.labels.all
                    .flatMap { listOf(it.createdAt, it.updatedAt) }
        assertThat(times).hasSize(2 * (1 + 2 + 3 + 2))
        assertThat(times.toSet()).hasSize(1)
    }

    enum class Numbers(
        val expectedCounter: Int,
    ) {
        OVER_TWO_COLUMNS(109),
        HIGHEST_BETWEEN_OTHERS(109),
        COLUMN_WITHOUT_CARDS(0),
        NO_COLUMNS(0),
    }

    // tests.md: be-import-export C32
    @ParameterizedTest
    @EnumSource
    fun `the board's counter is the highest number in the file`(numbers: Numbers) {
        val highestBetweenOthers =
            listOf(
                ImportedColumn("To do", listOf(importedCard(3), importedCard(7))),
                ImportedColumn("Done", listOf(importedCard(5), importedCard(109), importedCard(4))),
            )
        val file =
            when (numbers) {
                Numbers.OVER_TWO_COLUMNS -> importFile()
                Numbers.HIGHEST_BETWEEN_OTHERS -> importFile(columns = highestBetweenOthers)
                Numbers.COLUMN_WITHOUT_CARDS -> importFile(columns = listOf(ImportedColumn("To do", emptyList())))
                Numbers.NO_COLUMNS -> importFile(columns = emptyList())
            }

        val imported = service.importBoard(ann, file)

        assertThat(imported.board.lastCardNumber).isEqualTo(numbers.expectedCounter)
        assertThat(
            fixture.boards.all
                .single()
                .lastCardNumber,
        ).isEqualTo(numbers.expectedCounter)
    }
}
