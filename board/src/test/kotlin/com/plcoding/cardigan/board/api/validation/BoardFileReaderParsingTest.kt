package com.plcoding.cardigan.board.api.validation

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import com.plcoding.cardigan.board.domain.model.ImportedCard
import com.plcoding.cardigan.board.domain.model.ImportedColumn
import com.plcoding.cardigan.common.BOARD_FILE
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

class BoardFileReaderParsingTest {
    private val reader = BoardFileReader()

    // tests.md: be-import-export C09
    @ParameterizedTest
    @MethodSource("contentWithoutAnyJson")
    fun `content without any JSON is NOT_JSON for the whole file`(content: ByteArray) {
        assertFailure { reader.read(content, null) }
            .isInstanceOf<InvalidExportFileException>()
            .transform { it.path to it.rule }
            .isEqualTo("$" to "NOT_JSON")
    }

    // tests.md: be-import-export C09
    @ParameterizedTest
    @MethodSource("brokenJson")
    fun `content the parser refuses is NOT_JSON`(content: ByteArray) {
        assertFailure { reader.read(content, null) }
            .isInstanceOf<InvalidExportFileException>()
            .transform { it.rule }
            .isEqualTo("NOT_JSON")
    }

    // tests.md: be-import-export C10
    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        textBlock = """
            format                             | 1
            formatVersion                      | 1.0
            formatVersion                      | 1e0
            formatVersion                      | "1"
            formatVersion                      | true
            board                              | []
            board                              | ""
            board.name                         | 5
            board.labels                       | {}
            board.labels                       | ""
            board.labels[1]                    | "Bug"
            board.labels[0].color              | 3
            board.columns                      | {}
            board.columns[1].cards             | "x"
            board.columns[0].cards[1].number   | 7.0
            board.columns[0].cards[1].number   | "7"
            board.columns[0].cards[1].number   | true
            board.columns[0].cards[1].title    | false
            board.columns[0].cards[1].description | 123
            board.columns[0].cards[1].labels   | "Bug"
            board.columns[1].cards[0].labels[1] | 7""",
    )
    fun `value of another JSON type is WRONG_TYPE at its path`(
        path: String,
        json: String,
    ) {
        reader.assertRejected(fileWith(path to json), path, "WRONG_TYPE")
    }

    // tests.md: be-import-export C10
    @ParameterizedTest
    @ValueSource(strings = ["[]", "\"cardigan.board\""])
    fun `file that is not an object is WRONG_TYPE`(json: String) {
        reader.assertRejected(json, "$", "WRONG_TYPE")
    }

    // tests.md: be-import-export C11
    @ParameterizedTest
    @ValueSource(
        strings = [
            "format",
            "formatVersion",
            "board",
            "board.name",
            "board.labels",
            "board.columns",
            "board.labels[1].name",
            "board.labels[1].color",
            "board.columns[1].name",
            "board.columns[1].cards",
            "board.columns[0].cards[1].number",
            "board.columns[0].cards[1].title",
            "board.columns[0].cards[1].labels",
        ],
    )
    fun `missing field is REQUIRED at its path`(path: String) {
        reader.assertRejected(fileWithout(path), path, "REQUIRED")
    }

    // tests.md: be-import-export C11
    @ParameterizedTest
    @ValueSource(
        strings = [
            "format",
            "formatVersion",
            "board",
            "board.name",
            "board.labels",
            "board.columns",
            "board.labels[1].name",
            "board.labels[1].color",
            "board.columns[1].name",
            "board.columns[1].cards",
            "board.columns[0].cards[1].number",
            "board.columns[0].cards[1].title",
            "board.columns[0].cards[1].labels",
            "board.columns[0].cards[1].description",
            "board.labels[1]",
            "board.columns[1]",
            "board.columns[0].cards[1]",
            "board.columns[1].cards[0].labels[1]",
        ],
    )
    fun `null is REQUIRED at its path`(path: String) {
        reader.assertRejected(fileWith(path to "null"), path, "REQUIRED")
    }

    // tests.md: be-import-export C11
    @Test
    fun `file that is just null is REQUIRED`() {
        reader.assertRejected("null", "$", "REQUIRED")
    }

    // tests.md: be-import-export C11
    @Test
    fun `missing description is the empty string`() {
        val result = reader.read(fileWithout("board.columns[1].cards[0].description"))

        assertThat(
            result.columns[1]
                .cards[0]
                .description,
        ).isEqualTo("")
    }

    // tests.md: be-import-export C22
    @Test
    fun `white space after the JSON is accepted`() {
        assertThat(reader.read("$BOARD_FILE  \r\n\n ")).isEqualTo(reader.read(BOARD_FILE))
    }

    // tests.md: be-import-export C22
    @ParameterizedTest
    @ValueSource(strings = ["{}", "null", "]"])
    fun `anything else after the JSON is rejected`(trailing: String) {
        assertFailure { reader.read(BOARD_FILE + trailing) }.isInstanceOf<InvalidExportFileException>()
    }

    // tests.md: be-import-export C23
    @Test
    fun `timestamps and unknown fields may hold anything`() {
        val unknown = """{"a":[1,null,{"b":[]}]}"""
        val file =
            fileWith(
                "exportedAt" to """{"a":[1,null]}""",
                "extra" to unknown,
                "extras" to "[$unknown,[]]",
                "board.extra" to unknown,
                "board.extras" to "[$unknown,[]]",
                "board.labels[0].extra" to unknown,
                "board.labels[0].extras" to "[$unknown,[]]",
                "board.columns[0].extra" to unknown,
                "board.columns[0].extras" to "[$unknown,[]]",
                "board.columns[0].cards[1].createdAt" to "[]",
                "board.columns[0].cards[1].updatedAt" to "null",
                "board.columns[0].cards[1].id" to unknown,
                "board.columns[0].cards[1].position" to "[$unknown,[]]",
            )

        assertThat(reader.read(file)).isEqualTo(reader.read(BOARD_FILE))
    }

    // tests.md: be-import-export C47
    @Test
    fun `second columns field replaces the first completely`() {
        val second = jsonArray(listOf(columnJson("Later", listOf(cardJson(5, "Only card")))))
        val file = fileWith("board.columns" to """[${columnJson("Old", listOf(cardJson(1)))}],"columns":$second""")

        assertThat(reader.read(file).columns).containsExactly(
            ImportedColumn("Later", listOf(ImportedCard(5, "Only card", "", emptySet()))),
        )
    }

    // tests.md: be-import-export C47
    @Test
    fun `supported version after an unsupported one is accepted`() {
        val file = fileWith("formatVersion" to """2,"formatVersion":1""")

        assertThat(reader.read(file)).isEqualTo(reader.read(BOARD_FILE))
    }

    // tests.md: be-import-export C47
    @Test
    fun `unsupported version after a supported one is UNSUPPORTED_VERSION`() {
        val file = fileWith("formatVersion" to """1,"formatVersion":2""")

        reader.assertRejected(file, "formatVersion", "UNSUPPORTED_VERSION")
    }

    companion object {
        private const val DEEP = 100_000

        @JvmStatic
        fun contentWithoutAnyJson(): List<Arguments> =
            listOf(
                argumentSet("no bytes", ByteArray(0)),
                argumentSet("only spaces", "   ".toByteArray()),
                argumentSet("PNG", "\u0089PNG\r\n\u001a\n\u0000\u0000\u0000\rIHDR".toByteArray(Charsets.ISO_8859_1)),
            )

        @JvmStatic
        fun brokenJson(): List<Arguments> {
            val valid = fileWith()
            val nested = "[".repeat(DEEP) + "]".repeat(DEEP)
            val invalidUtf8 = fileWith("board.columns[0].cards[1].title" to "\"Fix\u00fflogin\"")
            return listOf(
                argumentSet("cut in half", valid.take(valid.length / 2).toByteArray()),
                argumentSet(
                    "trailing comma",
                    fileWith("board.labels" to "[${labelJson("Bug")},${labelJson("Docs")},]").toByteArray(),
                ),
                argumentSet("comment", valid.replaceFirst("{", "{// comment\n").toByteArray()),
                argumentSet("single quotes", valid.replace('"', '\'').toByteArray()),
                argumentSet("byte 0xFF in a title", invalidUtf8.toByteArray(Charsets.ISO_8859_1)),
                argumentSet(
                    "deep nesting in an unknown field",
                    fileWith("board.columns[0].cards[1].extra" to nested).toByteArray(),
                ),
                argumentSet("deep nesting in exportedAt", fileWith("exportedAt" to nested).toByteArray()),
            )
        }
    }
}
