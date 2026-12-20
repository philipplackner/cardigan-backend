package com.plcoding.cardigan.board.api.validation

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.startsWith
import com.plcoding.cardigan.board.domain.model.BoardImport
import com.plcoding.cardigan.board.domain.model.ImportedCard
import com.plcoding.cardigan.board.domain.model.ImportedColumn
import com.plcoding.cardigan.board.domain.model.ImportedLabel
import com.plcoding.cardigan.board.domain.model.LabelColor
import com.plcoding.cardigan.common.columnJson
import com.plcoding.cardigan.common.domain.exception.InvalidExportFileException
import com.plcoding.cardigan.common.fileWith
import com.plcoding.cardigan.common.fileWithout
import com.plcoding.cardigan.common.jsonArray
import com.plcoding.cardigan.common.labelJson
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.argumentSet
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

class BoardFileReaderRulesTest {
    private val reader = BoardFileReader()

    // tests.md: be-import-export C07
    @Test
    fun `valid file becomes a normalized BoardImport`() {
        val described =
            """{"number":4,"title":"\tFix\u00a0","description":"\r\na\r\nb\rc ",""" +
                """"labels":["STRASSE","stra\u00dfe","caf\u00e9"]}"""
        val blank = """{"number":2,"title":"Plan","description":" \n\t ","labels":[]}"""
        val file =
            """
            {
              "format": "cardigan.board",
              "formatVersion": 1,
              "board": {
                "name": "  Roadmap ",
                "key": " crd ",
                "labels": [${labelJson(" Stra\u00dfe ", "RED")}, ${labelJson("Cafe\u0301", "TEAL")}],
                "columns": [${columnJson("\u3000To do\u3000", listOf(described, blank))}]
              }
            }
            """

        assertThat(reader.read(file)).isEqualTo(
            BoardImport(
                name = "Roadmap",
                key = "CRD",
                labels =
                    listOf(ImportedLabel("Stra\u00dfe", LabelColor.RED), ImportedLabel("Caf\u00e9", LabelColor.TEAL)),
                columns =
                    listOf(
                        ImportedColumn(
                            name = "To do",
                            cards =
                                listOf(
                                    ImportedCard(4, "Fix", "a\nb\nc", setOf("strasse", "caf\u00e9")),
                                    ImportedCard(2, "Plan", "", emptySet()),
                                ),
                        ),
                    ),
            ),
        )
    }

    // tests.md: be-import-export C08
    @ParameterizedTest
    @ValueSource(strings = ["null", "12", "\"C1\"", "{\"a\":[1]}", "\"crd\""])
    fun `key argument replaces any key in the file`(fileKey: String) {
        assertThat(reader.read(fileWith("board.key" to fileKey), "CRDB").key).isEqualTo("CRDB")
    }

    // tests.md: be-import-export C08
    @Test
    fun `key argument replaces a missing key`() {
        assertThat(reader.read(fileWithout("board.key"), "CRDB").key).isEqualTo("CRDB")
    }

    // tests.md: be-import-export C08
    @Test
    fun `without a key argument the key of the file is normalized and used`() {
        assertThat(reader.read(fileWith("board.key" to "\"crd\"")).key).isEqualTo("CRD")
    }

    // tests.md: be-import-export C08
    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        textBlock = """
            null      | REQUIRED
            12        | WRONG_TYPE
            {"a":[1]} | WRONG_TYPE
            "C1"      | INVALID_FORMAT""",
    )
    fun `without a key argument a broken key in the file is rejected`(
        fileKey: String,
        rule: String,
    ) {
        reader.assertRejected(fileWith("board.key" to fileKey), "board.key", rule)
    }

    // tests.md: be-import-export C08
    @Test
    fun `without a key argument a missing key in the file is REQUIRED`() {
        reader.assertRejected(fileWithout("board.key"), "board.key", "REQUIRED")
    }

    // tests.md: be-import-export C12
    @ParameterizedTest
    @ValueSource(strings = ["Cardigan.board", "cardigan.card"])
    fun `any other format is UNSUPPORTED_FORMAT`(format: String) {
        reader.assertRejected(fileWith("format" to "\"$format\""), "format", "UNSUPPORTED_FORMAT")
    }

    // tests.md: be-import-export C12
    @ParameterizedTest
    @ValueSource(strings = ["0", "2", "-1", "4294967297"])
    fun `any other version is UNSUPPORTED_VERSION`(version: String) {
        reader.assertRejected(fileWith("formatVersion" to version), "formatVersion", "UNSUPPORTED_VERSION")
    }

    // tests.md: be-import-export C15
    @ParameterizedTest
    @ValueSource(
        strings = [
            "AMBER", "BLUE", "BROWN", "CYAN", "EMERALD", "FUCHSIA", "GREEN", "INDIGO", "LIME", "OLIVE",
            "ORANGE", "PINK", "PURPLE", "RED", "ROSE", "SKY", "SLATE", "TEAL", "VIOLET", "YELLOW",
        ],
    )
    fun `palette name is accepted as color`(color: String) {
        val result = reader.read(fileWith("board.labels[0].color" to "\"$color\""))

        assertThat(
            result.labels[0]
                .color.name,
        ).isEqualTo(color)
    }

    // tests.md: be-import-export C15
    @ParameterizedTest
    @ValueSource(strings = ["MAGENTA", "Teal", " TEAL ", "#FF0000"])
    fun `any other color is INVALID_VALUE`(color: String) {
        val path = "board.labels[0].color"

        reader.assertRejected(fileWith(path to "\"$color\""), path, "INVALID_VALUE")
    }

    // tests.md: be-import-export C16
    @ParameterizedTest
    @ValueSource(ints = [1, 1_000_000_000])
    fun `lowest and highest card number are accepted`(number: Int) {
        val result = reader.read(fileWith("board.columns[0].cards[1].number" to "$number"))

        assertThat(
            result.columns[0]
                .cards[1]
                .number,
        ).isEqualTo(number)
    }

    // tests.md: be-import-export C16
    @ParameterizedTest
    @ValueSource(strings = ["0", "-1", "1000000001", "4294967297", "9007199254740993"])
    fun `card number outside the limits is OUT_OF_RANGE`(number: String) {
        val path = "board.columns[0].cards[1].number"

        reader.assertRejected(fileWith(path to number), path, "OUT_OF_RANGE")
    }

    // tests.md: be-import-export C16
    @Test
    fun `card number of 2,000 digits is rejected`() {
        val file = fileWith("board.columns[0].cards[1].number" to "9".repeat(2_000))

        assertFailure { reader.read(file) }.isInstanceOf<InvalidExportFileException>()
    }

    // tests.md: be-import-export C17
    @Test
    fun `number used in another column is DUPLICATE_NUMBER`() {
        val path = "board.columns[1].cards[0].number"

        reader.assertRejected(fileWith(path to "3"), path, "DUPLICATE_NUMBER")
    }

    // tests.md: be-import-export C18
    @Test
    fun `declared labels that are equal after case folding are DUPLICATE_LABEL`() {
        val labels = jsonArray(listOf(labelJson("Stra\u00dfe"), labelJson("STRASSE")))

        assertFailure { reader.read(fileWith("board.labels" to labels)) }
            .isInstanceOf<InvalidExportFileException>()
            .transform { exception ->
                assertThat(exception.path).startsWith("board.labels[1]")
                exception.rule
            }.isEqualTo("DUPLICATE_LABEL")
    }

    // tests.md: be-import-export C18
    @Test
    fun `card label that isn't declared is UNDECLARED_LABEL`() {
        val file = fileWith("board.columns[1].cards[0].labels" to """["Docs","Urgent"]""")

        reader.assertRejected(file, "board.columns[1].cards[0].labels[1]", "UNDECLARED_LABEL")
    }

    // tests.md: be-import-export C18
    @Test
    fun `empty card label is rejected`() {
        val file = fileWith("board.columns[1].cards[0].labels" to """["Docs",""]""")

        assertFailure { reader.read(file) }.isInstanceOf<InvalidExportFileException>()
    }

    // tests.md: be-import-export C20
    @Test
    fun `card index starts at zero in every column`() {
        val columns =
            listOf(
                columnJson("A", listOf(cardJson(1), cardJson(2))),
                columnJson("B", listOf(cardJson(3))),
                columnJson("C", List(11) { cardJson(4 + it) } + cardJson(15, title = "")),
            )

        reader.assertRejected(
            fileWith("board.columns" to jsonArray(columns)),
            "board.columns[2].cards[11].title",
            "REQUIRED",
        )
    }

    // tests.md: be-import-export C21
    @ParameterizedTest
    @MethodSource("filesWithTwoViolations")
    fun `first violation in the check order is reported`(
        file: String,
        path: String,
        rule: String,
    ) {
        reader.assertRejected(file, path, rule)
    }

    companion object {
        @JvmStatic
        fun filesWithTwoViolations(): List<Arguments> {
            val tooManyColumns = "board.columns" to jsonArray(List(201) { columnJson("Column $it") })
            val tooManyLabels = "board.labels" to jsonArray(List(501) { labelJson("Label $it") })
            val wrongFormat = "format" to "\"cardigan.card\""
            val version2 = "formatVersion" to "2"
            val emptyName = "board.name" to "\"\""
            val wrongKey = "board.key" to "\"C1\""
            val unknownColor = "board.labels[0].color" to "\"MAGENTA\""
            val lastTitle = "board.columns[1].cards[0].title"
            val firstTitle = "board.columns[0].cards[0].title"

            return listOf(
                argumentSet(
                    "type before format",
                    fileWith(lastTitle to "5", wrongFormat),
                    lastTitle,
                    "WRONG_TYPE",
                ),
                argumentSet("format before version", fileWith(wrongFormat, version2), "format", "UNSUPPORTED_FORMAT"),
                argumentSet(
                    "version before item limits",
                    fileWith(version2, tooManyLabels),
                    "formatVersion",
                    "UNSUPPORTED_VERSION",
                ),
                argumentSet(
                    "columns limit before labels limit",
                    fileWith(tooManyColumns, tooManyLabels),
                    "board.columns",
                    "TOO_MANY_COLUMNS",
                ),
                argumentSet(
                    "item limits before board name",
                    fileWith(tooManyLabels, emptyName),
                    "board.labels",
                    "TOO_MANY_LABELS",
                ),
                argumentSet("board name before key", fileWith(emptyName, wrongKey), "board.name", "REQUIRED"),
                argumentSet("key before labels", fileWith(wrongKey, unknownColor), "board.key", "INVALID_FORMAT"),
                argumentSet(
                    "labels before columns",
                    fileWith(unknownColor, "board.columns[0].name" to "\"\""),
                    "board.labels[0].color",
                    "INVALID_VALUE",
                ),
                argumentSet(
                    "cards of a column before the next column",
                    fileWith(firstTitle to "\"\"", "board.columns[1].name" to "\"\""),
                    firstTitle,
                    "REQUIRED",
                ),
            )
        }
    }
}
