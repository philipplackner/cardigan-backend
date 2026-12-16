package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.matches
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.http.HttpMethod
import java.time.Instant

class CardE2eTest : CardApiE2eTest() {
    // tests.md: be-cards A01
    @Test
    fun `first card of a board has exactly the documented fields`() {
        clock.set(Instant.parse("2026-12-16T09:15:30.123Z"))
        token = signIn("december@example.com").token
        val board = createBoard(token)

        val result = postCard(board.id, board.x, """{"title":"Fix login"}""")

        assertThat(result.status).isEqualTo(201)
        val card = result.json()
        assertThat(card.id).matches(Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"))
        assertThat(card - "id").isEqualTo(
            mapOf(
                "columnId" to board.x,
                "number" to 1,
                "title" to "Fix login",
                "description" to "",
                "labels" to emptyList<Any>(),
                "position" to 0,
                "createdAt" to "2026-12-16T09:15:30.123Z",
                "updatedAt" to "2026-12-16T09:15:30.123Z",
            ),
        )
    }

    // tests.md: be-cards A02
    @Test
    fun `labels of a card are full label objects in name order`() {
        val board = createBoard(token)
        val (frontend, bug, api) = createLabels("frontend", "Bug", "api")
        val card = createCard(board.id, board.x, "Fix login")

        val updated = setLabels(board.id, card.id, frontend, bug, api)

        assertThat(updated.labels.names()).containsExactly("api", "Bug", "frontend")
        assertThat(updated.labels).isEqualTo(listLabels())
    }

    // tests.md: be-cards A03
    @Test
    fun `renamed label shows at its new place and leaves the card's time alone`() {
        val board = createBoard(token)
        val (bug, frontend) = createLabels("Bug", "frontend")
        val card = createCard(board.id, board.x, "Fix login")
        setLabels(board.id, card.id, bug, frontend)
        oneMinuteLater()

        updateLabel(bug.id, "name" to "Zebra")

        val after = getCard(board.id, card.id)
        assertThat(after.labels.names()).containsExactly("frontend", "Zebra")
        assertThat(after["updatedAt"]).isEqualTo(start)
    }

    // tests.md: be-cards A04
    @Test
    fun `new card is appended with a trimmed title`() {
        val board = createBoard(token)
        createCards(board.id, board.x, "A", "B")

        val result = postCard(board.id, board.x, """{"title":"  Fix login "}""")

        assertThat(result.status).isEqualTo(201)
        assertThat(result.json()["title"]).isEqualTo("Fix login")
        assertThat(result.json()["position"]).isEqualTo(2)
    }

    // tests.md: be-cards A05
    @Test
    fun `create ignores every field but the title`() {
        val board = createBoard(token)
        createCards(board.id, board.x, "A", "B")
        val label = createLabel("Bug")

        val result =
            postCard(
                board.id,
                board.x,
                json(
                    "title" to "Fix login",
                    "description" to "x",
                    "position" to 0,
                    "number" to 99,
                    "labelIds" to listOf(label.id),
                ),
            )

        assertThat(result.status).isEqualTo(201)
        val card = result.json()
        assertThat(card["description"]).isEqualTo("")
        assertThat(card.labels).isEmpty()
        assertThat(card["position"]).isEqualTo(2)
        assertThat(card["number"]).isEqualTo(3)
    }

    // tests.md: be-cards A06
    @Test
    fun `missing title is REQUIRED and stores nothing`() {
        val board = createBoard(token)

        postCard(board.id, board.x, "{}").assertFieldErrors(fieldError("title", "REQUIRED"))

        assertThat(getBoard(token, board.id)).isEqualTo(board)
    }

    // tests.md: be-cards A07
    @Test
    fun `title of 200 code points after trimming is accepted and 201 is TOO_LONG with max 200`() {
        val board = createBoard(token)
        val longest = "😀".repeat(200)

        assertThat(createCard(board.id, board.x, " $longest ")["title"]).isEqualTo(longest)
        postCard(board.id, board.x, json("title" to "😀".repeat(201)))
            .assertFieldErrors(fieldError("title", "TOO_LONG", "max" to 200))
    }

    // tests.md: be-cards A08
    @Test
    fun `line break in the title is INVALID_CHARACTER`() {
        val board = createBoard(token)

        postCard(board.id, board.x, """{"title":"a\nb"}""")
            .assertFieldErrors(fieldError("title", "INVALID_CHARACTER"))
    }

    // tests.md: be-cards A10
    @Test
    fun `numbers count across the columns of a board`() {
        val board = createBoard(token)

        val cards = listOf(createCard(board.id, board.x, "A"), createCard(board.id, board.y, "B"))

        assertThat(cards.map { it["number"] }).containsExactly(1, 2)
        assertThat(cards.map { it["position"] }).containsExactly(0, 0)
    }

    // tests.md: be-cards A11
    @Test
    fun `number of the deleted newest card is not reused`() {
        val board = createBoard(token)
        val cards = createCards(board.id, board.x, "A", "B", "C", "D")
        assertThat(deleteCard(board.id, cards.last().id).status).isEqualTo(204)

        val next = createCard(board.id, board.x, "E")

        assertThat(next["number"]).isEqualTo(5)
        assertThat(next["position"]).isEqualTo(3)
    }

    // tests.md: be-cards A12
    @Test
    fun `numbers of cards deleted with their column are not reused`() {
        val board = createBoard(token)
        createCard(board.id, board.x, "A")
        createCards(board.id, board.y, "B", "C")
        assertThat(delete("/api/v1/boards/${board.id}/columns/${board.y}", token).status).isEqualTo(204)

        assertThat(createCard(board.id, board.x, "D")["number"]).isEqualTo(4)
    }

    // tests.md: be-cards A13
    @Test
    fun `each board counts for itself`() {
        val first = createBoard(token, key = "AA")
        createCards(first.id, first.x, "A", "B", "C")
        val second = createBoard(token, key = "BB")

        assertThat(createCard(second.id, second.x, "A")["number"]).isEqualTo(1)
    }

    // tests.md: be-cards A14
    @Test
    fun `rejected create uses up no number`() {
        val board = createBoard(token)
        createCard(board.id, board.x, "A")

        postCard(board.id, board.x, """{"title":"   "}""").assertFieldErrors(fieldError("title", "REQUIRED"))

        assertThat(createCard(board.id, board.x, "B")["number"]).isEqualTo(2)
    }

    // tests.md: be-cards A15
    @Test
    fun `board rename and column create keep the card counter`() {
        val board = createBoard(token)
        createCard(board.id, board.x, "A")
        assertThat(patch("/api/v1/boards/${board.id}", token, """{"name":"Platform"}""").status).isEqualTo(200)
        createColumn(token, board.id, "Review")

        assertThat(createCard(board.id, board.x, "B")["number"]).isEqualTo(2)
    }

    // tests.md: be-cards A16
    @Test
    fun `loaded card equals its entry in the full board`() {
        val board = createBoard(token)
        val updated = fullCard(board.id, board.x)
        createCard(board.id, board.x, "Other")

        val card = getCard(board.id, updated.id)

        assertThat(card).isEqualTo(updated)
        assertThat(getBoard(token, board.id).cardsIn(board.x).single { it.id == card.id }).isEqualTo(card)
    }

    // tests.md: be-cards A17
    @Test
    fun `there is no card list endpoint`() {
        val board = createBoard(token)

        call(HttpMethod.GET, "/api/v1/boards/${board.id}/cards", token).assertProblem(ErrorCode.ROUTE_NOT_FOUND)
        call(HttpMethod.GET, "/api/v1/boards/${board.id}/columns/${board.x}/cards", token)
            .assertProblem(ErrorCode.ROUTE_NOT_FOUND)
    }

    // tests.md: be-cards A49
    @Test
    fun `delete of a middle card closes the gap and moves only the board's time`() {
        val board = createBoard(token)
        val (a, b, c) = createCards(board.id, board.x, "A", "B", "C")
        val later = oneMinuteLater()

        val result = deleteCard(board.id, b.id)

        assertThat(result.status).isEqualTo(204)
        assertThat(result.body).isEqualTo("")
        val after = getBoard(token, board.id)
        assertThat(after.cardsIn(board.x)).containsExactly(a, c + mapOf("position" to 1))
        assertThat(after["updatedAt"]).isEqualTo(later)
        assertThat(after.columns.updatedTimes()).containsExactly(start, start, start)
    }

    // tests.md: be-cards A50
    @Test
    fun `delete of a card keeps its labels`() {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "A")
        setLabels(board.id, card.id, createLabel("Bug"))
        val labels = listLabels()

        assertThat(deleteCard(board.id, card.id).status).isEqualTo(204)

        assertThat(labels.size).isEqualTo(1)
        assertThat(listLabels()).isEqualTo(labels)
    }

    // tests.md: be-cards A51
    @Test
    fun `second delete of a card is NOT_FOUND`() {
        val board = createBoard(token)
        val (a, _) = createCards(board.id, board.x, "A", "B")
        assertThat(deleteCard(board.id, a.id).status).isEqualTo(204)

        deleteCard(board.id, a.id).assertProblem(ErrorCode.NOT_FOUND)

        assertThat(getBoard(token, board.id).cardsIn(board.x).titlesAndPositions()).containsExactly("B" to 0)
    }

    // tests.md: be-cards A52
    @ParameterizedTest
    @EnumSource(names = ["UPDATE", "MOVE", "GET"])
    fun `deleted card is NOT_FOUND and nothing changes`(endpoint: CardEndpoint) {
        val board = createBoard(token)
        val (a, _) = createCards(board.id, board.x, "A", "B")
        assertThat(deleteCard(board.id, a.id).status).isEqualTo(204)
        val before = getBoard(token, board.id)
        oneMinuteLater()

        val result =
            when (endpoint) {
                CardEndpoint.UPDATE -> patchCard(board.id, a.id, """{"title":"X"}""")
                CardEndpoint.MOVE -> moveCard(board.id, a.id, board.y, 0)
                else -> requestCard(board.id, a.id)
            }

        result.assertProblem(ErrorCode.NOT_FOUND)
        assertThat(getBoard(token, board.id)).isEqualTo(before)
    }

    // tests.md: be-cards A53
    @Test
    fun `delete of a column deletes its cards and nothing else`() {
        val board = createBoard(token)
        val cards = createCards(board.id, board.x, "A", "B", "C")
        val bug = createLabel("Bug")
        setLabels(board.id, cards[1].id, bug)
        val kept = createCards(board.id, board.y, "D", "E")
        oneMinuteLater()

        assertThat(delete("/api/v1/boards/${board.id}/columns/${board.x}", token).status).isEqualTo(204)

        cards.forEach { requestCard(board.id, it.id).assertProblem(ErrorCode.NOT_FOUND) }
        assertThat(getBoard(token, board.id).cardsIn(board.y)).isEqualTo(kept)
        assertThat(listLabels()).containsExactly(bug)
    }

    // tests.md: be-cards A54
    @Test
    fun `delete of a board deletes its cards and nothing else`() {
        val bug = createLabel("Bug")
        val gone = createBoard(token, key = "AA")
        listOf(gone.x, gone.y).forEach { setLabels(gone.id, createCard(gone.id, it, "A").id, bug) }
        val kept = createBoard(token, key = "BB")
        setLabels(kept.id, createCard(kept.id, kept.x, "B").id, bug)
        val before = getBoard(token, kept.id)
        assertThat(storedCards(gone.id)).isEqualTo(2)

        assertThat(delete("/api/v1/boards/${gone.id}", token).status).isEqualTo(204)

        assertThat(storedCards(gone.id)).isEqualTo(0)
        assertThat(getBoard(token, kept.id)).isEqualTo(before)
        assertThat(listLabels()).containsExactly(bug)
    }

    // tests.md: be-cards A59
    @Test
    fun `create sets the board's time to the card's creation time and no other`() {
        val board = createBoard(token)
        val existing = createCard(board.id, board.x, "A")
        val later = oneMinuteLater()

        val created = createCard(board.id, board.x, "B")

        val after = getBoard(token, board.id)
        assertThat(created["createdAt"]).isEqualTo(later)
        assertThat(after["updatedAt"]).isEqualTo(later)
        assertThat(after.columns.single { it.id == board.x }["updatedAt"]).isEqualTo(start)
        assertThat(getCard(board.id, existing.id)["updatedAt"]).isEqualTo(start)
    }

    // tests.md: be-cards A63
    @Test
    fun `delete of a card moves its board to the front of the list`() {
        val a = createBoard(token, key = "AA")
        val card = createCard(a.id, a.x, "A")
        oneMinuteLater()
        val b = createBoard(token, key = "BB")
        oneMinuteLater()

        assertThat(deleteCard(a.id, card.id).status).isEqualTo(204)

        assertThat(listBoards(token).map { it.id }).containsExactly(a.id, b.id)
    }

    // tests.md: be-cards A74
    @Test
    fun `column with 500 cards takes another one at position 500`() {
        val board = createBoard(token)
        repeat(500) { createCard(board.id, board.x, "Card $it") }

        assertThat(createCard(board.id, board.x, "One more")["position"]).isEqualTo(500)

        assertThat(getBoard(token, board.id).cardsIn(board.x).map { it["position"] }).isEqualTo((0..500).toList())
    }

    // tests.md: be-cards A79
    @Test
    fun `uppercase IDs are accepted in path and body and returned lowercase`() {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "A")

        val result = moveCard(board.id.uppercase(), card.id.uppercase(), board.y.uppercase(), 0)

        assertThat(result.status).isEqualTo(200)
        val moved =
            result
                .json()
                .cards
                .single()
        assertThat(moved.id).isEqualTo(card.id)
        assertThat(moved["columnId"]).isEqualTo(board.y)
        assertThat(getBoard(token, board.id).cardsIn(board.y)).containsExactly(moved)
    }
}
