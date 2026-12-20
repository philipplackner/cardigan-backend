package com.plcoding.cardigan.board.infra.database.repository

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.test.context.TestPropertySource

@TestPropertySource(properties = ["spring.jpa.properties.hibernate.jdbc.batch_size=100"])
class BulkInsertTest : CardPersistenceTest() {
    // tests.md: be-import-export C34
    @ParameterizedTest
    @ValueSource(ints = [1_000, 1_001, 2_001])
    fun `every column and card is stored, whatever batch it is in`(count: Int) {
        val bug = savedLabel("Bug")
        val docs = savedLabel("Docs")
        val board = savedBoard()
        val newColumns =
            (0..2).map { column(board.id, it, createdAt = now.plusSeconds(1), updatedAt = now.plusSeconds(2)) }
        val newCards =
            List(count) { i ->
                val cardLabels = if (i % 2 == 0) arrayOf(bug) else arrayOf(bug, docs)
                card(
                    newColumns[i % 3],
                    i / 3,
                    *cardLabels,
                    description = "Text $i",
                    createdAt = now.plusSeconds(3),
                    updatedAt = now.plusSeconds(4),
                )
            }

        columns.insertAll(newColumns)
        cards.insertAll(newCards)
        flushAndClear()

        assertThat(boards.findByIdAndOwnerId(board.id, owner)).isEqualTo(board)
        assertThat(columns.findAllByBoardId(board.id)).isEqualTo(newColumns)
        assertThat(
            cards
                .findAllByBoardId(board.id)
                .sortedBy { it.number }
                .comparable(),
        ).isEqualTo(newCards.comparable())
    }
}
