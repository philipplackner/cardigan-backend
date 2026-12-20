package com.plcoding.cardigan.board.api.validation

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.board.domain.model.BoardImport
import com.plcoding.cardigan.board.domain.model.checkBoardKey
import com.plcoding.cardigan.board.domain.model.normalizeBoardKey
import com.plcoding.cardigan.common.domain.exception.FieldErrorCode
import com.plcoding.cardigan.common.domain.text.normalizeText
import com.plcoding.cardigan.common.fileWith
import com.plcoding.cardigan.common.labelJson
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.Executable
import org.junit.jupiter.api.function.ThrowingSupplier
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.argumentSet
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration

class BoardFileReaderTextTest {
    private val reader = BoardFileReader()

    enum class TextField(
        val path: String,
        val max: Int,
        val textIn: (BoardImport) -> String,
    ) {
        BOARD_NAME("board.name", 100, { it.name }),
        COLUMN_NAME("board.columns[1].name", 30, { it.columns[1].name }),
        CARD_TITLE("board.columns[0].cards[1].title", 200, {
            it.columns[0]
                .cards[1]
                .title
        }),
        CARD_DESCRIPTION("board.columns[0].cards[1].description", 10_000, {
            it.columns[0]
                .cards[1]
                .description
        }),

        // A third label, because the cards of the file use the first two.
        LABEL_NAME("board.labels[2].name", 30, { it.labels[2].name }),
        ;

        fun fileWithText(text: String): String =
            if (this == LABEL_NAME) fileWith("board.labels[2]" to labelJson(text)) else fileWith(path to "\"$text\"")
    }

    // tests.md: be-import-export C13
    @ParameterizedTest
    @EnumSource
    fun `text of exactly the maximum in code points is accepted, without the surrounding spaces`(field: TextField) {
        val text = "\ud83d\ude00".repeat(field.max)

        val result = reader.read(field.fileWithText("  $text "))

        assertThat(field.textIn(result)).isEqualTo(text)
    }

    // tests.md: be-import-export C13
    @ParameterizedTest
    @EnumSource
    fun `text one letter over the maximum is TOO_LONG`(field: TextField) {
        reader.assertRejected(field.fileWithText("x".repeat(field.max + 1)), field.path, "TOO_LONG")
    }

    // tests.md: be-import-export C13
    @ParameterizedTest
    @EnumSource(mode = EnumSource.Mode.EXCLUDE, names = ["CARD_DESCRIPTION"])
    fun `whitespace-only text is REQUIRED`(field: TextField) {
        reader.assertRejected(field.fileWithText(" \\t\u3000 "), field.path, "REQUIRED")
    }

    // tests.md: be-import-export C14
    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        textBlock = """
            board.name                            | "a\tb"
            board.name                            | "a\nb"
            board.columns[1].name                 | "a\tb"
            board.columns[1].name                 | "a\nb"
            board.columns[0].cards[1].title       | "a\tb"
            board.columns[0].cards[1].title       | "a\nb"
            board.labels[0].name                  | "a\tb"
            board.labels[0].name                  | "a\nb"
            board.columns[0].cards[1].title       | "a\u0000b"
            board.columns[0].cards[1].title       | "a\ud83db"
            board.columns[0].cards[1].description | "a\u0000b"
            board.columns[0].cards[1].description | "a\ud83db"""",
    )
    fun `escaped forbidden character is INVALID_CHARACTER`(
        path: String,
        json: String,
    ) {
        reader.assertRejected(fileWith(path to json), path, "INVALID_CHARACTER")
    }

    // tests.md: be-import-export C14
    @Test
    fun `tab and line break are accepted in a description`() {
        val result = reader.read(fileWith("board.columns[0].cards[1].description" to """"a\tb\nc""""))

        assertThat(
            result.columns[0]
                .cards[1]
                .description,
        ).isEqualTo("a\tb\nc")
    }

    // tests.md: be-import-export C48
    @ParameterizedTest
    @MethodSource("longRunsOfMarks")
    fun `long run of combining marks in a description is TOO_LONG within 2 seconds`(marks: String) {
        val path = "board.columns[0].cards[1].description"
        val file = fileWith(path to "\"$marks\"")

        assertTimeoutPreemptively(LIMIT, Executable { reader.assertRejected(file, path, "TOO_LONG") })
    }

    // tests.md: be-import-export C48
    @ParameterizedTest
    @MethodSource("longRunsOfMarks")
    fun `long run of combining marks in a key is TOO_LONG within 2 seconds`(marks: String) {
        val error = assertTimeoutPreemptively(LIMIT, ThrowingSupplier { checkBoardKey(normalizeBoardKey(marks)) })

        assertThat(error).isEqualTo(FieldErrorCode.TOO_LONG)
    }

    // tests.md: be-import-export C48
    @ParameterizedTest
    @ValueSource(
        strings = [
            "a\u0301\u0316b",
            "a\u0301\u0300\u0316\u0317b",
            "a\u0300\u0301\u0317\u0316b",
            "\u00e9\u0316\u0323\u0302",
            "\u1ec7\u0328\u0301x",
            "o\u0345\u0301\u0328\u0308",
            "a\u0344\u0316\u0301",
            "\u0344\u0323u\u0301\u0344",
            "\u0f40\u0f73\u0f71",
            "\u0f40\u0f72\u0f73\u0f71\u0316",
            "\u0f40\u0f75\u0f71\u0f74\u0f72",
            "\u0f40\u0f80\u0f81\u0f71\u0301",
            "\u0f73\u0f75\u0f81",
            "a\u0301\u0f73\u0316 b\u0f81\u0327\u0f75",
            // why: the JDK's normalizer doesn't know the second mark of the next two, so it has to keep its place.
            "a\u0301\ud834\udd27b",
            "a\u0301\ud803\udefa",
        ],
    )
    fun `short title with combining marks equals its normalized text`(title: String) {
        val result = reader.read(fileWith("board.columns[0].cards[1].title" to "\"$title\""))

        assertThat(
            result.columns[0]
                .cards[1]
                .title,
        ).isEqualTo(normalizeText(title))
    }

    companion object {
        private val LIMIT = Duration.ofSeconds(2)

        @JvmStatic
        fun longRunsOfMarks(): List<Arguments> =
            listOf(
                argumentSet("descending classes", "\u0301".repeat(1_000_000) + "\u0316".repeat(1_000_000)),
                argumentSet("U+0F73", "\u0f73".repeat(1_500_000)),
            )
    }
}
