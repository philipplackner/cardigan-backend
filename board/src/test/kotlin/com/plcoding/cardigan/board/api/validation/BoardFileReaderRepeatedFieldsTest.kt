package com.plcoding.cardigan.board.api.validation

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.common.BOARD_FILE
import com.plcoding.cardigan.common.fileWith
import com.plcoding.cardigan.common.jsonArray
import com.plcoding.cardigan.common.labelJson
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.argumentSet
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource

class BoardFileReaderRepeatedFieldsTest {
    private val reader = BoardFileReader()

    @ParameterizedTest
    @MethodSource("filesWhoseLastFieldsAreValid")
    fun `only the last of repeated fields counts`(file: String) {
        assertThat(reader.read(file, "CRD")).isEqualTo(reader.read(BOARD_FILE, "CRD"))
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        textBlock = """
            formatVersion                     | "1"  | formatVersion | 1
            board.name                        | 5    | name          | "Roadmap"
            board.columns[0].cards[1].number  | "3"  | number        | 3
            board.columns[0].cards[1].labels  | 7    | labels        | ["Bug"]""",
    )
    fun `a field of the wrong type doesn't count when the same field follows with a valid value`(
        path: String,
        wrong: String,
        name: String,
        valid: String,
    ) {
        val file = fileWith(path to """$wrong,"$name":$valid""")

        assertThat(reader.read(file)).isEqualTo(reader.read(BOARD_FILE))
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        textBlock = """
            board.name                       | "Roadmap","name":5      | WRONG_TYPE
            board.columns[0].cards[1].title  | "Fix","title":null      | REQUIRED
            board.labels[0].color            | "RED","color":"Teal"    | INVALID_VALUE""",
    )
    fun `a valid field doesn't hide a broken one that follows`(
        path: String,
        values: String,
        rule: String,
    ) {
        reader.assertRejected(fileWith(path to values), path, rule)
    }

    @Test
    fun `repeated fields in skipped entries don't shift the fields after them`() {
        val skipped = """{"name":1,"name":"a","color":2,"color":"RED"}"""
        val file =
            fileWith(
                "board.labels" to jsonArray(List(501) { labelJson("Label $it") } + skipped),
                "board.columns[0].name" to """5,"name":"To do"""",
            )

        reader.assertRejected(file, "board.labels", "TOO_MANY_LABELS")
    }

    private companion object {
        const val REPEATS = """{"name":1,"name":2,"cards":[{"title":3,"title":{"name":4,"name":5}}]}"""
        const val VERSION = "formatVersion"
        const val REPEATED_VERSION = """"1","formatVersion":1"""
        const val TITLE = "board.columns[0].cards[1].title"

        @JvmStatic
        fun filesWhoseLastFieldsAreValid(): List<Arguments> {
            val labels = jsonArray(listOf(labelJson("Bug", "RED"), labelJson("Docs", "TEAL")))
            return listOf(
                argumentSet("name written with an escape", fileWith(TITLE to """5,"t\u0069tle":"Fix login"""")),
                argumentSet("three times", fileWith(TITLE to """5,"title":$REPEATS,"title":"Fix login"""")),
                argumentSet(
                    "repeats inside an overridden value",
                    fileWith("board.labels" to "[$REPEATS],\"labels\":$labels"),
                ),
                argumentSet(
                    "repeats inside an unknown field before",
                    fileWith("format" to """"cardigan.board","extra":$REPEATS""", VERSION to REPEATED_VERSION),
                ),
                argumentSet(
                    "repeats inside the ignored key of the file before",
                    fileWith("board.key" to REPEATS, "board.labels" to "7,\"labels\":$labels"),
                ),
            )
        }
    }
}
