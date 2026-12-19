package com.plcoding.cardigan.board.api.validation

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.common.BOARD_FILE
import com.plcoding.cardigan.common.domain.text.normalizeText
import com.plcoding.cardigan.common.fileWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class BoardFileReaderAdversaryTest {
    private val reader = BoardFileReader()

    // adversary: be-import-export board-import-export > Unusual but readable files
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

    // adversary: be-import-export shared board-export-format > Import validates every rule of the domain
    @ParameterizedTest
    @ValueSource(strings = ["a\u0301\ud834\udd27b", "a\u0301\ud803\udefa"])
    fun `marks that the API's normalization doesn't know keep their place`(title: String) {
        val result = reader.read(fileWith("board.columns[0].cards[1].title" to "\"$title\""))

        assertThat(
            result.columns[0]
                .cards[1]
                .title,
        ).isEqualTo(normalizeText(title))
    }
}
