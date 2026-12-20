package com.plcoding.cardigan.board.api.validation

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.common.BOARD_FILE
import com.plcoding.cardigan.common.columnJson
import com.plcoding.cardigan.common.fileWith
import com.plcoding.cardigan.common.jsonArray
import com.plcoding.cardigan.common.labelJson
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class BoardFileReaderLimitsTest {
    private val reader = BoardFileReader()

    private fun columns(count: Int): List<String> = List(count) { columnJson("Column $it") }

    private fun labels(count: Int): List<String> = List(count) { labelJson("Label $it") }

    private fun cards(
        count: Int,
        firstNumber: Int = 1,
        labels: String = "[]",
    ): List<String> = List(count) { cardJson(firstNumber + it, labels = labels) }

    // tests.md: be-import-export C19
    @Test
    fun `201 columns are TOO_MANY_COLUMNS`() {
        reader.assertRejected(
            fileWith("board.columns" to jsonArray(columns(201))),
            "board.columns",
            "TOO_MANY_COLUMNS",
        )
    }

    // tests.md: be-import-export C19
    @Test
    fun `20,001 cards over two columns are TOO_MANY_CARDS`() {
        val columns = listOf(columnJson("A", cards(10_000)), columnJson("B", cards(10_001, firstNumber = 10_001)))

        reader.assertRejected(fileWith("board.columns" to jsonArray(columns)), "board.columns", "TOO_MANY_CARDS")
    }

    // tests.md: be-import-export C19
    @Test
    fun `501 labels are TOO_MANY_LABELS`() {
        reader.assertRejected(fileWith("board.labels" to jsonArray(labels(501))), "board.labels", "TOO_MANY_LABELS")
    }

    // tests.md: be-import-export C19
    @Test
    fun `10,001 card-label links over two columns are TOO_MANY_CARD_LABELS`() {
        val tenLabels = jsonArray(List(10) { "\"Label $it\"" })
        val columns =
            listOf(
                columnJson("A", cards(500, labels = tenLabels)),
                columnJson(
                    "B",
                    cards(500, firstNumber = 501, labels = tenLabels) + cardJson(1001, labels = """["Label 0"]"""),
                ),
            )
        val file = fileWith("board.labels" to jsonArray(labels(10)), "board.columns" to jsonArray(columns))

        reader.assertRejected(file, "board.columns", "TOO_MANY_CARD_LABELS")
    }

    // tests.md: be-import-export C50
    @ParameterizedTest
    @CsvSource(
        "board.columns, board.columns, TOO_MANY_COLUMNS",
        "board.columns[0].cards, board.columns, TOO_MANY_CARDS",
        "board.labels, board.labels, TOO_MANY_LABELS",
    )
    fun `1,500,000 empty objects break the item limit`(
        array: String,
        path: String,
        rule: String,
    ) {
        val emptyObjects = "{},".repeat(1_499_999) + "{}"

        reader.assertRejected(fileWith(array to "[$emptyObjects]"), path, rule)
    }

    // tests.md: be-import-export C50
    @Test
    fun `wrong type after 201 columns is not looked at`() {
        val file = fileWith("board.columns" to jsonArray(columns(201) + "5"))

        reader.assertRejected(file, "board.columns", "TOO_MANY_COLUMNS")
    }

    // tests.md: be-import-export C50
    @Test
    fun `wrong type after 20,001 cards is not looked at`() {
        val oneColumn = listOf(columnJson("A", cards(20_001) + "5"))
        val twoColumns =
            listOf(columnJson("A", cards(20_000)), columnJson("B", cards(1, firstNumber = 20_001) + "5"))

        reader.assertRejected(fileWith("board.columns" to jsonArray(oneColumn)), "board.columns", "TOO_MANY_CARDS")
        reader.assertRejected(fileWith("board.columns" to jsonArray(twoColumns)), "board.columns", "TOO_MANY_CARDS")
    }

    // tests.md: be-import-export C50
    @Test
    fun `wrong type after 501 labels is not looked at`() {
        val file = fileWith("board.labels" to jsonArray(labels(501) + "5"))

        reader.assertRejected(file, "board.labels", "TOO_MANY_LABELS")
    }

    // tests.md: be-import-export C50
    @Test
    fun `replaced columns field doesn't use up the limit`() {
        val own = """[${columnJson("Done", listOf(cardJson(7)))}]"""
        val file = fileWith("board.columns" to """${jsonArray(columns(201))},"columns":$own""")

        assertThat(reader.read(file)).isEqualTo(reader.read(fileWith("board.columns" to own)))
    }

    // tests.md: be-import-export C50
    @Test
    fun `deeply filled array as the ignored key of the file is skipped`() {
        val numbers = jsonArray(List(100_000) { "$it" })
        val filled = (1..100).fold(numbers) { inner, _ -> "[$inner,1]" }

        assertThat(reader.read(fileWith("board.key" to filled), "CRDB")).isEqualTo(reader.read(BOARD_FILE, "CRDB"))
    }
}
