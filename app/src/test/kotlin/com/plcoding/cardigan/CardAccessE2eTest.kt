package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.http.HttpMethod

class CardAccessE2eTest : CardApiE2eTest() {
    private fun everyRequestFor(
        boardId: String,
        cardId: String,
        columnId: String,
        token: String,
    ): Map<String, HttpResult> =
        mapOf(
            "get" to requestCard(boardId, cardId, token),
            "update" to patchCard(boardId, cardId, """{"title":"X"}""", token),
            "move" to moveCard(boardId, cardId, columnId, 0, token),
            "delete" to deleteCard(boardId, cardId, token),
        )

    // tests.md: be-cards A09
    @ParameterizedTest
    @EnumSource
    fun `card endpoint without a token is UNAUTHENTICATED`(endpoint: CardEndpoint) {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "A")
        val before = getBoard(token, board.id)
        val cards = "/api/v1/boards/${board.id}/columns/${board.x}/cards"
        val path = cardPath(board.id, card.id)
        val move = json("columnId" to board.y, "position" to 0)

        val result =
            when (endpoint) {
                CardEndpoint.CREATE -> call(HttpMethod.POST, cards, json = """{"title":"X"}""")
                CardEndpoint.GET -> call(HttpMethod.GET, path)
                CardEndpoint.UPDATE -> call(HttpMethod.PATCH, path, json = """{"title":"X"}""")
                CardEndpoint.MOVE -> call(HttpMethod.POST, "$path/move", json = move)
                CardEndpoint.DELETE -> call(HttpMethod.DELETE, path)
            }

        result.assertProblem(ErrorCode.UNAUTHENTICATED)
        assertThat(getBoard(token, board.id)).isEqualTo(before)
    }

    // tests.md: be-cards A68
    @Test
    fun `another user's card is NOT_FOUND, identical to IDs that never existed`() {
        val board = createBoard(token)
        val (card, _) = createCards(board.id, board.x, "A", "B")
        val before = getBoard(token, board.id)
        val bob = bob()
        oneMinuteLater()

        val foreign = everyRequestFor(board.id, card.id, board.y, bob)
        val unknown = everyRequestFor(UNKNOWN_ID, UNKNOWN_ID, UNKNOWN_ID, bob)

        foreign.values.forEach { it.assertProblem(ErrorCode.NOT_FOUND) }
        unknown.values.forEach { it.assertProblem(ErrorCode.NOT_FOUND) }
        assertThat(foreign.mapValues { it.value.body }).isEqualTo(unknown.mapValues { it.value.body })
        assertThat(getBoard(token, board.id)).isEqualTo(before)
    }

    // tests.md: be-cards A69
    @Test
    fun `another user's card under an own board is NOT_FOUND`() {
        val annBoard = createBoard(token)
        val annCard = createCard(annBoard.id, annBoard.x, "A")
        val annBefore = getBoard(token, annBoard.id)
        val bob = bob()
        val bobBoard = createBoard(bob)
        createCard(bobBoard.id, bobBoard.x, "B", bob)
        val bobBefore = getBoard(bob, bobBoard.id)
        oneMinuteLater()

        everyRequestFor(bobBoard.id, annCard.id, bobBoard.y, bob)
            .values
            .forEach { it.assertProblem(ErrorCode.NOT_FOUND) }

        assertThat(getBoard(token, annBoard.id)).isEqualTo(annBefore)
        assertThat(getBoard(bob, bobBoard.id)).isEqualTo(bobBefore)
    }

    // tests.md: be-cards A70
    @Test
    fun `card under another own board is NOT_FOUND`() {
        val first = createBoard(token, key = "AA")
        val card = createCard(first.id, first.x, "A")
        val firstBefore = getBoard(token, first.id)
        val second = createBoard(token, key = "BB")
        oneMinuteLater()

        everyRequestFor(second.id, card.id, second.x, token)
            .values
            .forEach { it.assertProblem(ErrorCode.NOT_FOUND) }

        assertThat(getBoard(token, first.id)).isEqualTo(firstBefore)
        assertThat(getBoard(token, second.id)).isEqualTo(second)
    }

    // tests.md: be-cards A71
    @Test
    fun `create in a column that isn't in the board is NOT_FOUND and stores no card`() {
        val first = createBoard(token, key = "AA")
        val second = createBoard(token, key = "BB")
        val bobBoard = createBoard(bob())

        listOf(second.id to first.x, second.id to bobBoard.x, bobBoard.id to bobBoard.x).forEach { (board, column) ->
            postCard(board, column, """{"title":"X"}""").assertProblem(ErrorCode.NOT_FOUND)
        }

        assertThat(
            jdbcTemplate.queryForObject("SELECT count(*) FROM board_service.cards", Int::class.java),
        ).isEqualTo(0)
    }

    // tests.md: be-cards A72
    @Test
    fun `malformed card ID is NOT_FOUND`() {
        val board = createBoard(token)

        requestCard(board.id, "abc").assertProblem(ErrorCode.NOT_FOUND)
    }

    // tests.md: be-cards A73
    @ParameterizedTest
    @EnumSource(names = ["UPDATE", "MOVE", "CREATE"])
    fun `missing reference wins over an invalid body`(endpoint: CardEndpoint) {
        val board = createBoard(token)
        createCard(board.id, board.x, "A")

        val result =
            when (endpoint) {
                CardEndpoint.UPDATE -> patchCard(board.id, UNKNOWN_ID, """{"title":""}""")
                CardEndpoint.MOVE -> postMove(board.id, UNKNOWN_ID, "{}")
                else -> postCard(board.id, UNKNOWN_ID, "{}")
            }

        result.assertProblem(ErrorCode.NOT_FOUND)
    }
}
