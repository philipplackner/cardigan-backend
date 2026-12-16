package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isIn
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import org.junit.jupiter.api.RepeatedTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.http.HttpMethod

class CardConcurrencyE2eTest : CardApiE2eTest() {
    private fun deleteColumn(
        boardId: String,
        columnId: String,
    ): HttpResult = delete("/api/v1/boards/$boardId/columns/$columnId", token)

    private fun requestBoard(boardId: String): HttpResult = call(HttpMethod.GET, "/api/v1/boards/$boardId", token)

    // tests.md: be-cards A64
    @Test
    fun `ten simultaneous creates get ten numbers and dense positions`() {
        val board = createBoard(token)
        val requests =
            listOf(board.x, board.y).flatMap { column ->
                (1..5).map { { postCard(board.id, column, """{"title":"Card $it"}""") } }
            }

        val results = race(*requests.toTypedArray())

        assertThat(results.map { it.status }).isEqualTo(List(10) { 201 })
        assertThat(results.map { it.json()["number"] as Int }.sorted()).isEqualTo((1..10).toList())
        val after = getBoard(token, board.id)
        listOf(board.x, board.y).forEach { column ->
            assertThat(after.cardsIn(column).map { it["position"] }).isEqualTo((0..4).toList())
        }
    }

    // tests.md: be-cards A65
    @RepeatedTest(10)
    fun `opposite moves at the same time both succeed and leave dense columns`() {
        val board = createBoard(token)
        val inX = createCards(board.id, board.x, "A", "B", "C").map { it.id }
        val inY = createCards(board.id, board.y, "D", "E", "F").map { it.id }

        val results =
            race(
                { moveCard(board.id, inX[0], board.y, 0) },
                { moveCard(board.id, inY[0], board.x, 0) },
            )

        assertThat(results.map { it.status }).containsExactly(200, 200)
        val after = getBoard(token, board.id)
        val cardsInX = after.cardsIn(board.x)
        val cardsInY = after.cardsIn(board.y)
        assertThat(cardsInX.map { it["position"] }).containsExactly(0, 1, 2)
        assertThat(cardsInY.map { it["position"] }).containsExactly(0, 1, 2)
        assertThat(cardsInX.map { it.id }.toSet()).isEqualTo(setOf(inX[1], inX[2], inY[0]))
        assertThat(cardsInY.map { it.id }.toSet()).isEqualTo(setOf(inY[1], inY[2], inX[0]))
    }

    // tests.md: be-cards A66
    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `move against a delete of the target column ends in one of the two serial results`(moveFirst: Boolean) {
        val board = createBoard(token)
        val (_, b, _) = createCards(board.id, board.x, "A", "B", "C")
        val sendMove = { moveCard(board.id, b.id, board.y, 0) }
        val sendDelete = { deleteColumn(board.id, board.y) }

        val (move, delete) =
            if (moveFirst) {
                lineUp("boards", board.id, sendMove, sendDelete)
            } else {
                lineUp("boards", board.id, sendDelete, sendMove).let { (delete, move) -> move to delete }
            }

        assertThat(delete.status).isEqualTo(204)
        assertThat(move.status).isIn(200, 404)
        val left = getBoard(token, board.id).cardsIn(board.x).titlesAndPositions()
        if (move.status == 200) {
            requestCard(board.id, b.id).assertProblem(ErrorCode.NOT_FOUND)
            assertThat(left).containsExactly("A" to 0, "C" to 1)
        } else {
            move.assertProblem(ErrorCode.NOT_FOUND)
            assertThat(left).containsExactly("A" to 0, "B" to 1, "C" to 2)
        }
    }

    // tests.md: be-cards A67
    @Test
    fun `simultaneous changes of title and description are both kept`() {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "Fix login")

        val (title, description) =
            lineUp(
                "boards",
                board.id,
                { patchCard(board.id, card.id, """{"title":"Fix logout"}""") },
                { patchCard(board.id, card.id, """{"description":"Steps"}""") },
            )

        assertThat(listOf(title.status, description.status)).containsExactly(200, 200)
        val after = getCard(board.id, card.id)
        assertThat(after["title"]).isEqualTo("Fix logout")
        assertThat(after["description"]).isEqualTo("Steps")
    }

    // tests.md: be-cards A99
    @Test
    fun `label delete that waited for attaching it removes it again with its own time`() {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "A")
        val bug = createLabel("Bug")
        oneMinuteLater()
        lateinit var deleteTime: String

        val (update, delete) =
            lineUp(
                "cards",
                card.id,
                { patchCard(board.id, card.id, json("labelIds" to listOf(bug.id))) },
                { deleteLabel(bug.id) },
                whileWaiting = { deleteTime = oneMinuteLater() },
            )

        assertThat(update.status).isEqualTo(200)
        assertThat(delete.status).isEqualTo(204)
        val after = getBoard(token, board.id)
        assertThat(after.allCards()).containsExactly(card + mapOf("updatedAt" to deleteTime))
        assertThat(after["updatedAt"]).isEqualTo(deleteTime)
    }

    // tests.md: be-cards A99
    @Test
    fun `attaching a label that waited for its delete is NOT_FOUND and changes nothing`() {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "A")
        val bug = createLabel("Bug")
        val before = getBoard(token, board.id)
        oneMinuteLater()

        val (delete, update) =
            lineUp(
                "labels",
                bug.id,
                { deleteLabel(bug.id) },
                { patchCard(board.id, card.id, json("labelIds" to listOf(bug.id))) },
            )

        assertThat(delete.status).isEqualTo(204)
        update.assertProblem(ErrorCode.NOT_FOUND)
        assertThat(getBoard(token, board.id)).isEqualTo(before)
    }

    // tests.md: be-cards A100
    @RepeatedTest(10)
    fun `two labels on the same boards are deleted at once`() {
        val x = createBoard(token, key = "XX")
        val y = createBoard(token, key = "YY")
        val onX = createCard(x.id, x.x, "A")
        val onY = createCard(y.id, y.x, "A")
        val first = createLabel("first")
        val second = createLabel("second")
        setLabels(x.id, onX.id, first)
        setLabels(y.id, onY.id, first)
        setLabels(y.id, onY.id, first, second)
        setLabels(x.id, onX.id, first, second)

        val results = race({ deleteLabel(first.id) }, { deleteLabel(second.id) })

        assertThat(results.map { it.status }).containsExactly(204, 204)
        assertThat(getCard(x.id, onX.id).labels).isEmpty()
        assertThat(getCard(y.id, onY.id).labels).isEmpty()
    }

    // tests.md: be-cards A101
    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `label delete and board delete at the same time both succeed`(boardFirst: Boolean) {
        val board = createBoard(token)
        val bug = createLabel("Bug")
        setLabels(board.id, createCard(board.id, board.x, "A").id, bug)
        val deleteBoard = { delete("/api/v1/boards/${board.id}", token) }
        val deleteBug = { deleteLabel(bug.id) }

        val (first, second) =
            if (boardFirst) {
                lineUp("boards", board.id, deleteBoard, deleteBug)
            } else {
                lineUp("boards", board.id, deleteBug, deleteBoard)
            }

        assertThat(listOf(first.status, second.status)).containsExactly(204, 204)
        requestBoard(board.id).assertProblem(ErrorCode.NOT_FOUND)
        assertThat(listLabels()).isEmpty()
    }

    // tests.md: be-cards A102
    @ParameterizedTest
    @ValueSource(ints = [0, 1])
    fun `label delete fails when an affected board stays locked and changes nothing`(locked: Int) {
        val bug = createLabel("Bug")
        val boardIds =
            listOf("XX", "YY").map { key ->
                val board = createBoard(token, key = key)
                setLabels(board.id, createCard(board.id, board.x, "A").id, bug)
                board.id
            }
        val before = boardIds.map { getBoard(token, it) }
        oneMinuteLater()

        val result = holdRowLock("boards", boardIds[locked]).use { start { deleteLabel(bug.id) }.result() }

        result.assertProblem(ErrorCode.INTERNAL_ERROR)
        assertThat(listLabels()).containsExactly(bug)
        assertThat(boardIds.map { getBoard(token, it) }).isEqualTo(before)
    }

    // tests.md: be-cards A103
    @Test
    fun `label delete doesn't wait for a board without the label`() {
        val bug = createLabel("Bug")
        val affected = createBoard(token, key = "XX")
        setLabels(affected.id, createCard(affected.id, affected.x, "A").id, bug)
        val other = createBoard(token, key = "YY")

        val result = holdRowLock("boards", other.id).use { start { deleteLabel(bug.id) }.result() }

        assertThat(result.status).isEqualTo(204)
    }

    // tests.md: be-cards A105
    @Test
    fun `board that lost the label while the delete waited keeps the time of that change`() {
        val board = createBoard(token)
        val bug = createLabel("Bug")
        val api = createLabel("api")
        val card = setLabels(board.id, createCard(board.id, board.x, "A").id, bug)
        val changeTime = oneMinuteLater()

        val (update, delete) =
            lineUp(
                "cards",
                card.id,
                { patchCard(board.id, card.id, json("labelIds" to listOf(api.id))) },
                { deleteLabel(bug.id) },
                whileWaiting = { oneMinuteLater() },
            )

        assertThat(update.status).isEqualTo(200)
        assertThat(delete.status).isEqualTo(204)
        val after = getBoard(token, board.id)
        assertThat(after.allCards())
            .containsExactly(card + mapOf("labels" to listOf(api), "updatedAt" to changeTime))
        assertThat(after["updatedAt"]).isEqualTo(changeTime)
        assertThat(listLabels()).containsExactly(api)
    }
}
