package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.matches
import com.plcoding.cardigan.common.BOARD_FILE
import com.plcoding.cardigan.common.columnJson
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import com.plcoding.cardigan.common.fileWith
import com.plcoding.cardigan.common.fileWithout
import com.plcoding.cardigan.common.jsonArray
import com.plcoding.cardigan.common.labelJson
import org.junit.jupiter.api.Named
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import java.util.Base64
import java.util.concurrent.TimeUnit

@ExtendWith(OutputCaptureExtension::class)
class BoardImportE2eTest : BoardFileApiE2eTest() {
    private val uuid = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

    private fun Json.card(number: Int): Json = allCards().single { it["number"] == number }

    // tests.md: be-import-export A10
    @Test
    fun `import returns the full board that is stored`() {
        val bug = createLabel("bug", "BLUE")
        val now = oneMinuteLater()

        val board = importFile(BOARD_FILE).imported()

        val docs = listLabels().single { it["name"] == "Docs" }
        val (toDo, done) = board.columns
        val (shipIt, fixLogin) = toDo.cards
        val writeDocs = done.cards.single()
        assertThat(board).isEqualTo(
            mapOf(
                "id" to board.id,
                "name" to "Roadmap",
                "key" to "CRD",
                "createdAt" to now,
                "updatedAt" to now,
                "columns" to
                    listOf(
                        column(
                            toDo.id,
                            "To do",
                            0,
                            now,
                            card(shipIt.id, toDo.id, 109, "Ship it", "", 0, now),
                            card(fixLogin.id, toDo.id, 3, "Fix login", "", 1, now, bug),
                        ),
                        column(
                            done.id,
                            "Done",
                            1,
                            now,
                            card(writeDocs.id, done.id, 7, "Write docs", "a\nb", 0, now, bug, docs),
                        ),
                    ),
            ),
        )
        assertThat(docs - "id").isEqualTo(
            mapOf("name" to "Docs", "color" to "TEAL", "createdAt" to now, "updatedAt" to now),
        )
        val ids =
            listOf(board.id, toDo.id, done.id, shipIt.id, fixLogin.id, writeDocs.id, bug.id, docs.id)
        ids.forEach { assertThat(it).matches(uuid) }
        assertThat(ids.toSet()).hasSize(ids.size)
        assertThat(getBoard(token, board.id)).isEqualTo(board)
        assertThat(listBoards(token).map { it.id to it["cardCount"] }).containsExactly(board.id to 3)
    }

    private fun column(
        id: String,
        name: String,
        position: Int,
        time: String,
        vararg cards: Json,
    ): Json =
        mapOf(
            "id" to id,
            "name" to name,
            "position" to position,
            "createdAt" to time,
            "updatedAt" to time,
            "cards" to cards.toList(),
        )

    private fun card(
        id: String,
        columnId: String,
        number: Int,
        title: String,
        description: String,
        position: Int,
        time: String,
        vararg labels: Json,
    ): Json =
        mapOf(
            "id" to id,
            "columnId" to columnId,
            "number" to number,
            "title" to title,
            "description" to description,
            "labels" to labels.toList(),
            "position" to position,
            "createdAt" to time,
            "updatedAt" to time,
        )

    // tests.md: be-import-export A11
    @Test
    fun `exporting an imported board gives the same file`() {
        val board = createBoard(token)
        val x = board.x
        val y = board.y
        val twin = createColumn(token, board.id, "To do").id
        val (first, deleted) = createCards(board.id, x, "First", "Deleted")
        val (third, fourth) = createCards(board.id, x, "Third", "Fourth")
        assertThat(deleteCard(board.id, deleted.id).status).isEqualTo(204)
        val labels = listOf("Äpfel", "ｚ", "😀", "Zebra").map { createLabel(it) }
        updateCard(board.id, first.id, "title" to "👨‍👩‍👧 看板 \"x\"", "description" to "\ta\n\n\tb\tc")
        setLabels(board.id, first.id, *labels.toTypedArray())
        setLabels(board.id, third.id, labels[2])
        assertThat(moveCard(board.id, fourth.id, x, 0).status).isEqualTo(200)
        assertThat(moveCard(board.id, third.id, twin, 0).status).isEqualTo(200)
        assertThat(move(token, board.id, y, 0).status).isEqualTo(200)
        val exported = exportBoard(board.id)
        val bob = bob()
        oneMinuteLater()

        val imported = importFile(exported.body.toByteArray(), token = bob).imported()

        val exportedAgain = exportBoard(imported.id, bob)
        assertThat(withoutTimes(exportedAgain.json())).isEqualTo(withoutTimes(exported.json()))
    }

    private fun withoutTimes(json: Any?): Any? =
        when (json) {
            is Map<*, *> -> (json - setOf("exportedAt", "createdAt", "updatedAt")).mapValues { withoutTimes(it.value) }
            is List<*> -> json.map { withoutTimes(it) }
            else -> json
        }

    // tests.md: be-import-export A12
    @Test
    fun `everything gets the time of the import`() {
        val now = oneMinuteLater()

        val board = importFile(BOARD_FILE).imported()

        val labels = listLabels()
        assertThat(labels).hasSize(2)
        val entities =
            listOf(board) + board.columns + board.allCards() + board.allCards().flatMap { it.labels } + labels
        entities.forEach { entity ->
            assertThat(entity["createdAt"] to entity["updatedAt"], "times of $entity").isEqualTo(now to now)
        }
    }

    enum class NumberedCards(
        val highest: Int?,
        val next: Int,
    ) {
        THREE(109, 110),
        NONE(null, 1),
        MAXIMUM(1_000_000_000, 1_000_000_001),
        ;

        fun file(): String =
            when (this) {
                THREE -> {
                    BOARD_FILE
                }

                NONE -> {
                    fileWith("board.columns[0].cards" to "[]", "board.columns[1].cards" to "[]")
                }

                MAXIMUM -> {
                    fileWith(
                        "board.columns[0].cards" to jsonArray(listOf(cardJson(1_000_000_000))),
                        "board.columns[1].cards" to "[]",
                    )
                }
            }
    }

    // tests.md: be-import-export A13
    @ParameterizedTest
    @MethodSource("numberedCards")
    fun `the next card gets a number above the highest in the file`(cards: NumberedCards) {
        val board = importFile(cards.file()).imported()
        cards.highest?.let { assertThat(deleteCard(board.id, board.card(it).id).status).isEqualTo(204) }

        val created = createCard(board.id, board.columns[0].id, "Next")

        assertThat(created["number"]).isEqualTo(cards.next)
    }

    // tests.md: be-import-export A14
    @Test
    fun `file without columns gives a board without columns`() {
        val board = importFile(fileWith("board.columns" to "[]", "board.labels" to "[]")).imported()

        assertThat(board.columns).isEmpty()
        assertThat(getBoard(token, board.id).columns).isEmpty()
    }

    // tests.md: be-import-export A15
    @Test
    fun `labels of the file reuse the user's labels by name`() {
        val bug = createLabel("bug", "BLUE")
        oneMinuteLater()

        val board = importFile(fileWith("board.columns[0].cards[1].labels" to """["Bug","bug"," BUG "]""")).imported()

        assertThat(board.card(3).labels).containsExactly(bug)
        val labels = listLabels()
        assertThat(labels.map { it["name"] to it["color"] })
            .containsExactlyInAnyOrder("bug" to "BLUE", "Docs" to "TEAL")
        assertThat(labels.single { it["name"] == "bug" }).isEqualTo(bug)
    }

    // tests.md: be-import-export A16
    @Test
    fun `a used key is 409 and stores nothing, and a key part solves it`() {
        val old = createBoard(token)

        storingNothing { importFile(BOARD_FILE) }.assertKeyAlreadyUsed()
        assertThat(listLabels()).isEmpty()

        val board = importFile(BOARD_FILE, key = "CRDB").imported()
        assertThat(contentOf(board)).isEqualTo(contentOfF(key = "CRDB"))
        assertThat(getBoard(token, old.id)).isEqualTo(old)
    }

    // tests.md: be-import-export A17
    @ParameterizedTest
    @MethodSource("unusualPartHeaders")
    fun `the headers of the parts don't matter`(request: UnusualParts) {
        val board = importParts(*request.parts).imported()

        assertThat(board["key"]).isEqualTo(request.expectedKey)
    }

    class UnusualParts(
        val expectedKey: String,
        vararg val parts: BodyPart,
    )

    // tests.md: be-import-export A18
    @Test
    fun `the first of two file parts counts`() {
        val first = filePart(fileWith("board.key" to "\"AAA\"").toByteArray())
        val second = filePart(fileWith("board.key" to "\"BBB\"").toByteArray())

        assertThat(importParts(first, second).imported()["key"]).isEqualTo("AAA")

        assertThat(listBoards(token)).hasSize(1)
    }

    // tests.md: be-import-export A18
    @Test
    fun `the first of two key parts counts`() {
        val file = filePart(BOARD_FILE.toByteArray())

        assertThat(importParts(file, BodyPart("key", "AAA"), BodyPart("key", "BBB")).imported()["key"])
            .isEqualTo("AAA")

        assertThat(listBoards(token)).hasSize(1)
    }

    // tests.md: be-import-export A19
    @Test
    fun `a key in the query string is ignored`() {
        val path = "$IMPORT?key=ZZZ"

        assertThat(importFile(BOARD_FILE, path = path).imported()["key"]).isEqualTo("CRD")
        assertThat(importFile(BOARD_FILE, key = "CRDB", path = path).imported()["key"]).isEqualTo("CRDB")
    }

    // tests.md: be-import-export A20
    @Test
    fun `parts with other names are ignored`() {
        val note = BodyPart("note", "x".repeat(1_024))

        val board = importParts(note, filePart(BOARD_FILE.toByteArray()), note).imported()

        assertThat(contentOf(board)).isEqualTo(contentOfF())
    }

    // tests.md: be-import-export A21
    @Test
    fun `an invalid key is reported before an invalid file`() {
        importFile(PNG, key = "C1").assertFieldErrors(fieldError("key", "INVALID_FORMAT"))
    }

    // tests.md: be-import-export A22
    @Test
    fun `a missing file and an invalid key are reported together`() {
        importParts(BodyPart("key", "C"))
            .assertFieldErrors(fieldError("file", "REQUIRED"), fieldError("key", "TOO_SHORT", "min" to 2))
    }

    @Test
    fun `a multipart body without any part misses its file`() {
        sendMultipart("--$BOUNDARY--\r\n".toByteArray()).assertFieldErrors(fieldError("file", "REQUIRED"))
    }

    // tests.md: be-import-export A23
    @Test
    fun `an empty file part is an invalid file`() {
        importFile(ByteArray(0)).assertInvalidFile()
    }

    // tests.md: be-import-export A24
    @Test
    fun `an invalid file is reported before a used key`() {
        createBoard(token, key = "CRDB")
        val file = fileWith("board.columns[0].cards[0].title" to "\"${"a".repeat(201)}\"")

        importFile(file, key = "CRDB").assertInvalidFile()
    }

    // tests.md: be-import-export A25
    @Test
    fun `the key part is normalized`() {
        assertThat(importFile(BOARD_FILE, key = " crdb ").imported()["key"]).isEqualTo("CRDB")
    }

    // tests.md: be-import-export A26
    @ParameterizedTest
    @ValueSource(strings = ["", "   "])
    fun `a blank key part doesn't fall back to the file's key`(key: String) {
        storingNothing { importFile(BOARD_FILE, key = key) }.assertFieldErrors(fieldError("key", "REQUIRED"))
    }

    // tests.md: be-import-export A27
    @ParameterizedTest
    @MethodSource("filesWithBrokenKey")
    fun `with a key part the key in the file is never checked`(file: String) {
        assertThat(importFile(file, key = "CRDB").imported()["key"]).isEqualTo("CRDB")
    }

    // tests.md: be-import-export A28
    @ParameterizedTest
    @MethodSource("invalidFiles")
    fun `an invalid file is 422 without a hint and stores nothing`(file: ByteArray) {
        storingNothing { importFile(file) }.assertInvalidFile()
    }

    // tests.md: be-import-export A29
    @ParameterizedTest
    @MethodSource("filesWithIgnoredProblems")
    fun `what isn't checked doesn't stop an import`(
        file: String,
        lastDescription: String,
    ) {
        val board = importFile(file).imported()

        assertThat(contentOf(board)).isEqualTo(contentOfF(lastDescription = lastDescription))
    }

    // tests.md: be-import-export A54
    @Test
    fun `the last of two equal fields counts`() {
        val file = fileWith("board.columns[0].cards[0].title" to """"One","title":"Two"""")

        assertThat(contentOf(importFile(file).imported())).isEqualTo(contentOfF(firstTitle = "Two"))
    }

    // tests.md: be-import-export A54
    @Test
    fun `a UTF-8 byte order mark is accepted`() {
        val file = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + BOARD_FILE.trim().toByteArray()

        assertThat(contentOf(importFile(file).imported())).isEqualTo(contentOfF())
    }

    // tests.md: be-import-export A55
    @Test
    fun `a file nested too deep is invalid and not an internal error`(output: CapturedOutput) {
        val file = fileWith("extra" to "[".repeat(100_000) + "]".repeat(100_000))

        storingNothing { importFile(file) }.assertInvalidFile()

        assertThat(
            output.all
                .lines()
                .filter { " ERROR " in it },
        ).isEmpty()
    }

    private fun cardsWithTenThousandLinks(labels: List<String>): List<String> =
        (1..2_000).map { number -> cardJson(number, labels = List(5) { labels[(number * 5 + it) % labels.size] }) }

    private val fiveLabels = listOf("Bug", "Docs", "api", "web", "ios")

    private fun linkFile(cards: List<String>): String =
        fileWith(
            "board.labels" to jsonArray(fiveLabels.map { labelJson(it) }),
            "board.columns" to jsonArray(listOf(columnJson("To do", cards))),
        )

    // tests.md: be-import-export A30
    @Test
    fun `a file at every item limit is imported`() {
        val labels = (1..500).map { "Label $it" }
        val cards = cardsWithTenThousandLinks(labels) + (2_001..20_000).map { cardJson(it) }
        val columns = cards.chunked(100).mapIndexed { index, columnCards -> columnJson("Column $index", columnCards) }
        check(columns.size == 200)
        val file =
            fileWith("board.labels" to jsonArray(labels.map { labelJson(it) }), "board.columns" to jsonArray(columns))

        val result = importFile(file)

        assertThat(result.status).isEqualTo(201)
        assertThat(listBoards(token).map { it["cardCount"] }).containsExactly(20_000)
        assertThat(storedRows()).isEqualTo(
            mapOf("boards" to 1, "columns" to 200, "cards" to 20_000, "card_labels" to 10_000, "labels" to 500),
        )
    }

    // tests.md: be-import-export A31
    @Test
    fun `one link over the limit is 422`() {
        val file = linkFile(cardsWithTenThousandLinks(fiveLabels) + cardJson(2_001, labels = listOf("Bug")))

        storingNothing { importFile(file) }.assertInvalidFile()
    }

    // tests.md: be-import-export A32
    @Test
    fun `names of the same label on one card count as one link`() {
        val cards = cardsWithTenThousandLinks(fiveLabels).drop(1) + cardJson(1, labels = fiveLabels + "bug")

        assertThat(importFile(linkFile(cards)).status).isEqualTo(201)
    }

    // tests.md: be-import-export A57
    @ParameterizedTest
    @MethodSource("combiningMarks")
    fun `a file full of combining marks is rejected within five seconds`(marks: String) {
        val empty = fileWith("board.columns[0].cards[0].description" to "\"\"").toByteArray().size
        val available = MAX_FILE_SIZE - empty
        val perMark =
            marks
                .substring(0, 1)
                .toByteArray()
                .size
        val count = available / perMark
        val text =
            marks
                .first()
                .toString()
                .repeat(count / 2) +
                marks
                    .last()
                    .toString()
                    .repeat(count - count / 2)
        val json = fileWith("board.columns[0].cards[0].description" to "\"$text\"")
        val file = (json + " ".repeat(available - count * perMark)).toByteArray()
        check(file.size == MAX_FILE_SIZE)

        val result = storingNothing { start { importFile(file) }.get(5, TimeUnit.SECONDS) }

        result.assertInvalidFile()
    }

    // tests.md: be-import-export A57
    @Test
    fun `a key part full of combining marks is rejected within five seconds`() {
        val key = "\u0301".repeat(1_250_000) + "\u0316".repeat(1_250_000)
        check(key.toByteArray().size == 5_000_000)

        val result = storingNothing { start { importFile(BOARD_FILE, key = key) }.get(5, TimeUnit.SECONDS) }

        result.assertFieldErrors(fieldError("key", "TOO_LONG", "max" to 5))
    }

    private companion object {
        const val MAX_FILE_SIZE = 5_242_880

        val PNG: ByteArray =
            Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
            )

        @JvmStatic
        fun numberedCards(): List<NumberedCards> = NumberedCards.entries

        @JvmStatic
        fun unusualPartHeaders(): List<Named<UnusualParts>> {
            val file = BOARD_FILE.toByteArray()
            return listOf(
                Named.of("3 MB without a file name", UnusualParts("CRD", BodyPart("file", fileOfSize(3_000_000)))),
                Named.of("image", UnusualParts("CRD", BodyPart("file", file, "photo.png", "image/png"))),
                Named.of("long file name", UnusualParts("CRD", BodyPart("file", file, "😀".repeat(255)))),
                Named.of(
                    "key as a file",
                    UnusualParts(
                        "CRDB",
                        BodyPart("file", file, "board.json"),
                        BodyPart("key", "CRDB".toByteArray(), "key.bin", "application/octet-stream"),
                    ),
                ),
            )
        }

        @JvmStatic
        fun filesWithBrokenKey(): List<Named<String>> =
            listOf(
                Named.of("missing", fileWithout("board.key")),
                Named.of("C1", fileWith("board.key" to "\"C1\"")),
                Named.of("12", fileWith("board.key" to "12")),
            )

        private fun invalid(
            name: String,
            file: String,
        ): Named<ByteArray> = Named.of(name, file.toByteArray())

        private fun invalidWith(
            path: String,
            json: String,
            name: String = "$path $json",
        ): Named<ByteArray> = invalid(name, fileWith(path to json))

        @JvmStatic
        fun invalidFiles(): List<Named<ByteArray>> {
            val firstCard = "board.columns[0].cards[0]"
            val manyLabels = listOf("Bug", "Docs") + (1..499).map { "Label $it" }
            val oneInvalidCard = (201..250).map { cardJson(it) } + cardJson(251, title = "")
            return listOf(
                invalidWith("$firstCard.description", "null"),
                invalidWith("board.columns[2]", "null"),
                invalidWith("board.columns[0].cards[2]", "null"),
                invalidWith("$firstCard.labels", "[null]"),
                invalidWith("formatVersion", "1.0"),
                invalidWith("$firstCard.number", "7.0"),
                invalidWith("$firstCard.number", "\"7\""),
                invalid("two files", BOARD_FILE + BOARD_FILE),
                invalid("text after the file", "$BOARD_FILE end"),
                invalid("array", "[]"),
                invalid("null", "null"),
                invalid("string", "\"cardigan.board\""),
                Named.of("PNG", PNG),
                invalidWith("formatVersion", "2"),
                invalidWith("board.labels", jsonArray(manyLabels.map { labelJson(it) }), name = "501 labels"),
                invalidWith("$firstCard.title", "\"${"a".repeat(201)}\"", name = "201 characters"),
                invalidWith("board.labels[0].color", "\"MAGENTA\""),
                invalidWith("board.labels[0].color", "\"Teal\""),
                invalid("no title", fileWithout("$firstCard.title")),
                invalidWith("$firstCard.description", "123"),
                invalidWith("board.columns[0].cards", jsonArray(oneInvalidCard), name = "one invalid card of 51"),
                invalidWith("$firstCard.number", "7", name = "number 7 twice"),
                invalidWith("$firstCard.number", "0"),
                invalidWith("$firstCard.number", "9007199254740993"),
                invalidWith("$firstCard.labels", "[\"Urgent\"]"),
                invalidWith("board.labels[2]", labelJson("bug"), name = "labels Bug and bug"),
            )
        }

        @JvmStatic
        fun filesWithIgnoredProblems(): List<Array<Any>> {
            val cards = listOf("board.columns[0].cards[0]", "board.columns[0].cards[1]", "board.columns[1].cards[0]")
            val timestamps = listOf("exportedAt") + cards.flatMap { listOf("$it.createdAt", "$it.updatedAt") }
            return listOf(
                arrayOf(Named.of("unknown field", fileWith("${cards[0]}.estimate" to "5")), "a\nb"),
                arrayOf(Named.of("no description", fileWithout("${cards[2]}.description")), ""),
                arrayOf(Named.of("broken timestamp", fileWith("${cards[0]}.createdAt" to "\"yesterday\"")), "a\nb"),
                arrayOf(Named.of("no timestamps", fileWithout(*timestamps.toTypedArray())), "a\nb"),
            )
        }

        /** The characters of the first and of the second half of a text. */
        @JvmStatic
        fun combiningMarks(): List<Named<String>> =
            listOf(
                Named.of("descending combining classes", "\u0301\u0316"),
                Named.of("marks that decompose", "\u0F73\u0F73"),
            )
    }
}
