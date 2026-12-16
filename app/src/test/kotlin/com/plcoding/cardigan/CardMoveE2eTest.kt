package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class CardMoveE2eTest : CardApiE2eTest() {
    private fun HttpResult.movedCards(): List<Json> {
        assertThat(status, "move status").isEqualTo(200)
        assertThat(json().keys, "move fields").isEqualTo(setOf("cards"))
        return json().cards
    }

    private fun outOfRange(max: Int): Json =
        mapOf("field" to "position", "code" to "OUT_OF_RANGE", "min" to 0, "max" to max)

    private fun required(field: String): Json = mapOf("field" to field, "code" to "REQUIRED")

    // tests.md: be-cards A35
    @Test
    fun `move within the column returns its cards once in their new order`() {
        val board = createBoard(token)
        val (a, _, _) = createCards(board.id, board.x, "A", "B", "C")

        val cards = moveCard(board.id, a.id, board.x, 2).movedCards()

        assertThat(cards.titlesAndPositions()).containsExactly("B" to 0, "C" to 1, "A" to 2)
    }

    // tests.md: be-cards A36
    @Test
    fun `move into the middle of another column returns the source's cards, then the target's`() {
        val board = createBoard(token)
        val (_, b, _) = createCards(board.id, board.x, "A", "B", "C")
        createCards(board.id, board.y, "D", "E")

        val cards = moveCard(board.id, b.id, board.y, 1).movedCards()

        assertThat(cards.map { Triple(it["title"], it["columnId"], it["position"]) }).containsExactly(
            Triple("A", board.x, 0),
            Triple("C", board.x, 1),
            Triple("D", board.y, 0),
            Triple("B", board.y, 1),
            Triple("E", board.y, 2),
        )
        val after = getBoard(token, board.id)
        assertThat(cards).isEqualTo(after.cardsIn(board.x) + after.cardsIn(board.y))
    }

    // tests.md: be-cards A37
    @Test
    fun `move to the end of another column`() {
        val board = createBoard(token)
        val a = createCard(board.id, board.x, "A")
        createCards(board.id, board.y, "B", "C", "D")

        val cards = moveCard(board.id, a.id, board.y, 3).movedCards()

        assertThat(cards.last().id).isEqualTo(a.id)
        assertThat(cards.last()["position"]).isEqualTo(3)
    }

    // tests.md: be-cards A38
    @Test
    fun `move of the only card into an empty column`() {
        val board = createBoard(token)
        val a = createCard(board.id, board.x, "A")

        val moved = moveCard(board.id, a.id, board.y, 0).movedCards().single()

        assertThat(moved.id).isEqualTo(a.id)
        assertThat(moved["columnId"]).isEqualTo(board.y)
        assertThat(moved["position"]).isEqualTo(0)
        assertThat(getBoard(token, board.id).cardsIn(board.x)).isEmpty()
    }

    // tests.md: be-cards A39
    @Test
    fun `moved card keeps everything but its place and updated time`() {
        val board = createBoard(token)
        createCard(board.id, board.x, "First")
        val card = fullCard(board.id, board.x)
        oneMinuteLater()

        moveCard(board.id, card.id, board.y, 0).movedCards()

        val placement = setOf("columnId", "position", "updatedAt")
        assertThat(getCard(board.id, card.id) - placement).isEqualTo(card - placement)
    }

    // tests.md: be-cards A40
    @Test
    fun `third column is neither returned nor changed`() {
        val board = createBoard(token)
        val (a, _) = createCards(board.id, board.x, "A", "B")
        createCards(board.id, board.y, "C", "D")
        createCards(board.id, board.z, "E", "F")
        val before = getBoard(token, board.id)
        oneMinuteLater()

        val cards = moveCard(board.id, a.id, board.y, 0).movedCards()

        assertThat(cards.filter { it["columnId"] == board.z }).isEmpty()
        assertThat(getBoard(token, board.id).column("Done")).isEqualTo(before.column("Done"))
    }

    // tests.md: be-cards A41
    @Test
    fun `position equal to the count of the own column is OUT_OF_RANGE and changes nothing`() {
        val board = createBoard(token)
        val (a, _, _) = createCards(board.id, board.x, "A", "B", "C")
        val before = getBoard(token, board.id)
        oneMinuteLater()

        assertThat(moveCard(board.id, a.id, board.x, 3).singleFieldError()).isEqualTo(outOfRange(max = 2))

        assertThat(getBoard(token, board.id)).isEqualTo(before)
    }

    // tests.md: be-cards A42
    @Test
    fun `position over the count of another column is OUT_OF_RANGE and changes nothing`() {
        val board = createBoard(token)
        val a = createCard(board.id, board.x, "A")
        createCards(board.id, board.y, "B", "C", "D")
        val before = getBoard(token, board.id)
        oneMinuteLater()

        assertThat(moveCard(board.id, a.id, board.y, 4).singleFieldError()).isEqualTo(outOfRange(max = 3))

        assertThat(getBoard(token, board.id)).isEqualTo(before)
    }

    // tests.md: be-cards A43
    @Test
    fun `empty target column takes only position 0`() {
        val board = createBoard(token)
        val a = createCard(board.id, board.x, "A")

        assertThat(moveCard(board.id, a.id, board.y, 1).singleFieldError()).isEqualTo(outOfRange(max = 0))
    }

    // tests.md: be-cards A44
    @Test
    fun `negative and huge positions are OUT_OF_RANGE`() {
        val board = createBoard(token)
        val (a, _, _) = createCards(board.id, board.x, "A", "B", "C")

        assertThat(moveCard(board.id, a.id, board.x, -1).singleFieldError()).isEqualTo(outOfRange(max = 2))
        assertThat(moveCard(board.id, a.id, board.x, "99999999999999999999").singleFieldError())
            .isEqualTo(outOfRange(max = 2))
    }

    // tests.md: be-cards A45
    @Test
    fun `missing or null column and position are REQUIRED`() {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "A")

        fun errorsOf(body: String) =
            postMove(board.id, card.id, body).assertProblem(ErrorCode.VALIDATION_FAILED).fieldErrors

        assertThat(errorsOf("{}")).containsExactlyInAnyOrder(required("columnId"), required("position"))
        assertThat(errorsOf("""{"columnId":null,"position":null}"""))
            .containsExactlyInAnyOrder(required("columnId"), required("position"))
        assertThat(errorsOf("""{"position":0}""")).containsExactly(required("columnId"))
    }

    // tests.md: be-cards A46
    @Test
    fun `malformed column ID is INVALID_FORMAT and hides the range check`() {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "A")

        assertThat(moveCard(board.id, card.id, "abc", -1).singleFieldError())
            .isEqualTo(mapOf("field" to "columnId", "code" to "INVALID_FORMAT"))
    }

    // tests.md: be-cards A47
    @Test
    fun `position of another type is MALFORMED_REQUEST`() {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "A")

        val problem = moveCard(board.id, card.id, board.x, "\"a\"").assertProblem(ErrorCode.MALFORMED_REQUEST)

        assertThat(problem.fieldErrors).isEmpty()
    }

    enum class UnreachableColumn { UNKNOWN, OTHER_OWN_BOARD, OTHER_USER }

    // tests.md: be-cards A48
    @ParameterizedTest
    @EnumSource
    fun `target column that can't be reached is NOT_FOUND before the range is checked`(target: UnreachableColumn) {
        val first = createBoard(token, key = "AA")
        val (card, _) = createCards(first.id, first.x, "A", "B")
        val second = createBoard(token, key = "BB")
        createCard(second.id, second.x, "C")
        val bob = bob()
        val bobBoard = createBoard(bob)

        fun state() = listOf(getBoard(token, first.id), getBoard(token, second.id), getBoard(bob, bobBoard.id))
        val before = state()
        oneMinuteLater()
        val columnId =
            when (target) {
                UnreachableColumn.UNKNOWN -> UNKNOWN_ID
                UnreachableColumn.OTHER_OWN_BOARD -> second.x
                UnreachableColumn.OTHER_USER -> bobBoard.x
            }

        moveCard(first.id, card.id, columnId, -1).assertProblem(ErrorCode.NOT_FOUND)
        postMove(first.id, card.id, """{"columnId":"$columnId"}""").assertProblem(ErrorCode.NOT_FOUND)
        postMove(first.id, card.id, """{"columnId":"$columnId","position":null}""").assertProblem(ErrorCode.NOT_FOUND)

        assertThat(state()).isEqualTo(before)
    }

    // tests.md: be-cards A57
    @Test
    fun `move to the current place changes nothing`() {
        val board = createBoard(token)
        val cards = createCards(board.id, board.x, "A", "B", "C")
        val before = getBoard(token, board.id)
        oneMinuteLater()

        assertThat(moveCard(board.id, cards[1].id, board.x, 1).movedCards()).isEqualTo(cards)

        assertThat(getBoard(token, board.id)).isEqualTo(before)
    }

    // tests.md: be-cards A61
    @Test
    fun `move within the column moves only the board's time`() {
        val board = createBoard(token)
        val (_, _, c) = createCards(board.id, board.x, "A", "B", "C")
        val later = oneMinuteLater()

        moveCard(board.id, c.id, board.x, 0).movedCards()

        val after = getBoard(token, board.id)
        assertThat(after["updatedAt"]).isEqualTo(later)
        assertThat(after.cardsIn(board.x).updatedTimes()).containsExactly(start, start, start)
        assertThat(after.columns.updatedTimes()).containsExactly(start, start, start)
    }

    // tests.md: be-cards A62
    @Test
    fun `move to another column moves the time of the card and the board only`() {
        val board = createBoard(token)
        val (_, b, _) = createCards(board.id, board.x, "A", "B", "C")
        createCards(board.id, board.y, "D", "E")
        val later = oneMinuteLater()

        moveCard(board.id, b.id, board.y, 0).movedCards()

        val after = getBoard(token, board.id)
        assertThat(after["updatedAt"]).isEqualTo(later)
        assertThat(after.allCards().associate { it["title"] to it["updatedAt"] })
            .isEqualTo(mapOf("A" to start, "B" to later, "C" to start, "D" to start, "E" to start))
        assertThat(after.columns.updatedTimes()).containsExactly(start, start, start)
    }
}
