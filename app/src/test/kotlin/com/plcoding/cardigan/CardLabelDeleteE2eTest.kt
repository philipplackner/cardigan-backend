package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import org.junit.jupiter.api.Test

class CardLabelDeleteE2eTest : CardApiE2eTest() {
    private fun Json.mapCards(changeCard: (Json) -> Json): Json =
        this + mapOf("columns" to columns.map { it + mapOf("cards" to it.cards.map(changeCard)) })

    // tests.md: be-cards A93
    @Test
    fun `label delete removes it from the cards of every board and moves the time of those cards and boards`() {
        val (bug, api) = listOf("Bug", "api").map { createLabel(it) }
        val x = createBoard(token, key = "XX")
        listOf(x.x, x.y).forEach { setLabels(x.id, createCard(x.id, it, "A").id, bug) }
        val y = createBoard(token, key = "YY")
        setLabels(y.id, createCard(y.id, y.x, "A").id, bug)
        val z = createBoard(token, key = "ZZ")
        val (labeled, _) = createCards(z.id, z.x, "A", "B")
        setLabels(z.id, labeled.id, api)
        val (xBefore, yBefore, zBefore) = listOf(x, y, z).map { getBoard(token, it.id) }
        val later = oneMinuteLater()

        assertThat(deleteLabel(bug.id).status).isEqualTo(204)

        fun Json.afterDelete() =
            mapCards { it + mapOf("labels" to emptyList<Any>(), "updatedAt" to later) } + mapOf("updatedAt" to later)
        assertThat(getBoard(token, x.id)).isEqualTo(xBefore.afterDelete())
        assertThat(getBoard(token, y.id)).isEqualTo(yBefore.afterDelete())
        assertThat(getBoard(token, z.id)).isEqualTo(zBefore)
    }

    // tests.md: be-cards A94
    @Test
    fun `label delete keeps other labels and leaves other cards alone`() {
        val (bug, api) = listOf("Bug", "api").map { createLabel(it) }
        val board = createBoard(token)
        val (first, second) = createCards(board.id, board.x, "A", "B")
        val both = setLabels(board.id, first.id, bug, api)
        val onlyApi = setLabels(board.id, second.id, api)
        val later = oneMinuteLater()

        assertThat(deleteLabel(bug.id).status).isEqualTo(204)

        assertThat(getBoard(token, board.id).cardsIn(board.x))
            .containsExactly(both + mapOf("labels" to listOf(api), "updatedAt" to later), onlyApi)
    }

    // tests.md: be-cards A95
    @Test
    fun `label delete keeps positions and numbers and the card counter`() {
        val bug = createLabel("Bug")
        val board = createBoard(token)
        val cards = createCards(board.id, board.x, "A", "B", "C")
        cards.drop(1).forEach { setLabels(board.id, it.id, bug) }

        assertThat(deleteLabel(bug.id).status).isEqualTo(204)
        createCard(board.id, board.x, "D")

        assertThat(
            getBoard(token, board.id).cardsIn(board.x).map { Triple(it["title"], it["number"], it["position"]) },
        ).containsExactly(Triple("A", 1, 0), Triple("B", 2, 1), Triple("C", 3, 2), Triple("D", 4, 3))
    }

    // tests.md: be-cards A96
    @Test
    fun `delete of an unused label changes no board`() {
        val (unused, api) = listOf("unused", "api").map { createLabel(it) }
        val board = createBoard(token)
        setLabels(board.id, createCard(board.id, board.x, "A").id, api)
        val before = getBoard(token, board.id)
        oneMinuteLater()

        assertThat(deleteLabel(unused.id).status).isEqualTo(204)

        assertThat(getBoard(token, board.id)).isEqualTo(before)
        assertThat(listLabels()).containsExactly(api)
    }

    // tests.md: be-cards A97
    @Test
    fun `delete of another user's label is NOT_FOUND and the card keeps it`() {
        val bug = createLabel("Bug")
        val board = createBoard(token)
        val card = setLabels(board.id, createCard(board.id, board.x, "A").id, bug)
        val before = getBoard(token, board.id)
        val bob = bob()
        oneMinuteLater()

        deleteLabel(bug.id, bob).assertProblem(ErrorCode.NOT_FOUND)

        assertThat(getBoard(token, board.id)).isEqualTo(before)
        assertThat(getCard(board.id, card.id).labels).containsExactly(bug)
    }

    // tests.md: be-cards A98
    @Test
    fun `recolored label shows on the card and moves no card's and no board's time`() {
        val bug = createLabel("Bug", "RED")
        val board = createBoard(token)
        setLabels(board.id, createCard(board.id, board.x, "A").id, bug)
        oneMinuteLater()

        updateLabel(bug.id, "color" to "BLUE")

        val after = getBoard(token, board.id)
        val card = after.allCards().single()
        assertThat(card.labels.single()["color"]).isEqualTo("BLUE")
        assertThat(card["updatedAt"]).isEqualTo(start)
        assertThat(after["updatedAt"]).isEqualTo(start)
    }
}
