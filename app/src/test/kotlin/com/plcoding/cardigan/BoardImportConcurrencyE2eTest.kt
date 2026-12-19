package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotEqualTo
import com.plcoding.cardigan.common.BOARD_FILE
import com.plcoding.cardigan.common.columnJson
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import com.plcoding.cardigan.common.fileWith
import com.plcoding.cardigan.common.jsonArray
import com.plcoding.cardigan.common.labelJson
import org.junit.jupiter.api.RepeatedTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class BoardImportConcurrencyE2eTest : BoardFileApiE2eTest() {
    private fun Json.labelsOfCard(number: Int): List<Json> = allCards().single { it["number"] == number }.labels

    private fun fileWithLabels(
        key: String,
        labels: List<String>,
    ): String =
        fileWith(
            "board.key" to "\"$key\"",
            "board.labels" to jsonArray(labels.map { labelJson(it) }),
            "board.columns" to jsonArray(listOf(columnJson("To do", listOf(cardJson(1, labels = labels))))),
        )

    // tests.md: be-import-export A44
    @RepeatedTest(10)
    fun `of two simultaneous imports with one key, one wins`() {
        val results = race({ importFile(BOARD_FILE) }, { importFile(BOARD_FILE) })

        assertThat(results.map { it.status }).containsExactlyInAnyOrder(201, 409)
        results.single { it.status == 409 }.assertKeyAlreadyUsed()
        assertThat(listBoards(token).map { it["cardCount"] }).containsExactly(3)
        assertThat(listLabels().names()).containsExactlyInAnyOrder("Bug", "Docs")
    }

    // tests.md: be-import-export A45
    @Test
    fun `a label that another request is creating is reused`() {
        val result =
            insertLabelInOpenTransaction(UNKNOWN_ID, "docs").use { transaction ->
                val import = start { importFile(BOARD_FILE) }
                awaitWaiting(import)
                transaction.commit()
                import.result()
            }

        val docs =
            result
                .imported()
                .labelsOfCard(7)
                .single { it["name"] != "Bug" }
        assertThat(Triple(docs.id, docs["name"], docs["color"])).isEqualTo(Triple(UNKNOWN_ID, "docs", "BLUE"))
        assertThat(listLabels().names()).containsExactlyInAnyOrder("Bug", "docs")
    }

    // tests.md: be-import-export A46
    @Test
    fun `a label that is being deleted is created again`() {
        val old = createLabel("Bug", "BLUE")

        val result =
            openTransaction("DELETE FROM board_service.labels WHERE id = ?::uuid", old.id).use { transaction ->
                val import = start { importFile(BOARD_FILE) }
                awaitWaiting(import)
                transaction.commit()
                import.result()
            }

        val board = result.imported()
        val bug = listLabels().single { it["name"] == "Bug" }
        assertThat(bug.id).isNotEqualTo(old.id)
        assertThat(bug["color"]).isEqualTo("RED")
        assertThat(board.labelsOfCard(3)).containsExactly(bug)
        assertThat(board.labelsOfCard(7).first { it["name"] == "Bug" }).isEqualTo(bug)
    }

    // tests.md: be-import-export A47
    @RepeatedTest(20)
    fun `simultaneous imports with the same new labels both succeed`() {
        val labels = (1..20).map { "Label $it" }

        val results =
            race(
                { importFile(fileWithLabels("AAA", labels)) },
                { importFile(fileWithLabels("BBB", labels.reversed())) },
            )

        assertThat(results.map { it.status }).containsExactly(201, 201)
        assertThat(listLabels().names()).containsExactlyInAnyOrder(*labels.toTypedArray())
    }

    // tests.md: be-import-export A48
    @Test
    fun `a label delete waits for the import that uses the label`() {
        val bug = createLabel("Bug")

        val (import, delete) =
            insertBoardInOpenTransaction().use { transaction ->
                val import = start { importFile(BOARD_FILE) }
                awaitWaiting(import)
                val delete = start { deleteLabel(bug.id) }
                awaitWaiting(import, delete)
                transaction.rollback()
                import.result() to delete.result()
            }

        val board = import.imported()
        assertThat(delete.status).isEqualTo(204)
        val labelsOfCards = getBoard(token, board.id).allCards().flatMap { it.labels.names() }
        assertThat(labelsOfCards).doesNotContain("Bug")
        assertThat(listLabels().names()).doesNotContain("Bug")
    }

    // tests.md: be-import-export A49
    @Test
    fun `an import gives up on a locked label at the lock timeout and stores nothing`() {
        val bug = createLabel("Bug")

        holdRowLock("labels", bug.id).use {
            storingNothing {
                val import = start { importFile(BOARD_FILE) }
                awaitWaiting(import)
                import.result()
            }.assertProblem(ErrorCode.INTERNAL_ERROR)
        }

        assertThat(listLabels()).containsExactly(bug)
    }

    // tests.md: be-import-export A50
    @Test
    fun `a card update with the same label doesn't wait for an import`() {
        val bug = createLabel("Bug")
        val other = createBoard(token, key = "OTH")
        val card = createCard(other.id, other.x, "Other card")

        val import =
            insertBoardInOpenTransaction().use { transaction ->
                val import = start { importFile(BOARD_FILE) }
                awaitWaiting(import)

                val update = start { patchCard(other.id, card.id, json("labelIds" to listOf(bug.id))) }.result()

                assertThat(update.status, "card update").isEqualTo(200)
                assertThat(import.isDone, "import ended").isFalse()
                transaction.rollback()
                import.result()
            }

        assertThat(import.status).isEqualTo(201)
    }

    // tests.md: be-import-export A60
    @ParameterizedTest
    @ValueSource(strings = ["Roadmap", "constraint \"x\""])
    fun `a key taken while the import runs is a conflict`(boardName: String) {
        val file = fileWith("board.name" to "\"${boardName.replace("\"", "\\\"")}\"")

        val result =
            insertBoardInOpenTransaction().use { transaction ->
                val import = start { importFile(file) }
                awaitWaiting(import)
                transaction.commit()
                import.result()
            }

        result.assertKeyAlreadyUsed()
        assertThat(listLabels()).isEmpty()
        assertThat(listBoards(token).map { it.id }).containsExactly(UNKNOWN_ID)
    }

    // tests.md: be-import-export A61
    @Test
    fun `overlapping new labels in opposite order don't deadlock`() {
        val labels = listOf("a", "m", "z")

        val results =
            insertLabelInOpenTransaction(UNKNOWN_ID, "m").use { transaction ->
                val first = start { importFile(fileWithLabels("AAA", labels)) }
                val second = start { importFile(fileWithLabels("BBB", labels.reversed())) }
                awaitWaiting(first, second)
                transaction.rollback()
                listOf(first.result(), second.result())
            }

        assertThat(results.map { it.status }).containsExactly(201, 201)
        assertThat(listLabels().names()).containsExactlyInAnyOrder("a", "m", "z")
    }
}
