package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class CardUpdateE2eTest : CardApiE2eTest() {
    // tests.md: be-cards A18
    @Test
    fun `title change keeps everything else`() {
        val board = createBoard(token)
        createCard(board.id, board.x, "First")
        val card = fullCard(board.id, board.x)
        val later = oneMinuteLater()

        val result = patchCard(board.id, card.id, """{"title":" Fix logout "}""")

        assertThat(result.status).isEqualTo(200)
        assertThat(result.json()).isEqualTo(card + mapOf("title" to "Fix logout", "updatedAt" to later))
        assertThat(getCard(board.id, card.id)).isEqualTo(result.json())
    }

    // tests.md: be-cards A19
    @Test
    fun `description keeps inner line breaks and tabs`() {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "A")

        val result = patchCard(board.id, card.id, """{"description":" a\r\nb\tc "}""")

        assertThat(result.status).isEqualTo(200)
        assertThat(result.json()["description"]).isEqualTo("a\nb\tc")
    }

    // tests.md: be-cards A20
    @Test
    fun `whitespace-only description removes it`() {
        val board = createBoard(token)
        val card = fullCard(board.id, board.x)

        assertThat(updateCard(board.id, card.id, "description" to "  ")["description"]).isEqualTo("")
        assertThat(getCard(board.id, card.id)["description"]).isEqualTo("")
    }

    // tests.md: be-cards A21
    @Test
    fun `description of 10000 code points is accepted and 10001 is TOO_LONG with max 10000`() {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "A")
        val longest = "😀".repeat(10_000)

        updateCard(board.id, card.id, "description" to longest)
        assertThat(getCard(board.id, card.id)["description"]).isEqualTo(longest)

        patchCard(board.id, card.id, json("description" to "😀".repeat(10_001)))
            .assertFieldErrors(fieldError("description", "TOO_LONG", "max" to 10_000))
        assertThat(getCard(board.id, card.id)["description"]).isEqualTo(longest)
    }

    // tests.md: be-cards A22
    @Test
    fun `null fields are REQUIRED and change nothing`() {
        val board = createBoard(token)
        val card = fullCard(board.id, board.x)
        val before = getBoard(token, board.id)
        oneMinuteLater()

        patchCard(board.id, card.id, """{"title":null,"description":null,"labelIds":null}""").assertFieldErrors(
            fieldError("description", "REQUIRED"),
            fieldError("labelIds", "REQUIRED"),
            fieldError("title", "REQUIRED"),
        )

        assertThat(getBoard(token, board.id)).isEqualTo(before)
    }

    // tests.md: be-cards A23
    @Test
    fun `one invalid field stores none of the others`() {
        val board = createBoard(token)
        val (bug, api) = createLabels("Bug", "api")
        val card = createCard(board.id, board.x, "A")
        setLabels(board.id, card.id, bug)
        val before = getBoard(token, board.id)
        oneMinuteLater()

        patchCard(
            board.id,
            card.id,
            json("title" to "New", "labelIds" to listOf(api.id), "description" to "a".repeat(10_001)),
        ).assertFieldErrors(fieldError("description", "TOO_LONG", "max" to 10_000))

        assertThat(getBoard(token, board.id)).isEqualTo(before)
    }

    // tests.md: be-cards A24
    @Test
    fun `column, position and number in an update are ignored`() {
        val board = createBoard(token)
        val third = createCards(board.id, board.x, "A", "B", "C").last()

        val updated =
            updateCard(
                board.id,
                third.id,
                "title" to "Fix logout",
                "columnId" to board.y,
                "position" to 0,
                "number" to 99,
            )

        assertThat(updated["title"]).isEqualTo("Fix logout")
        assertThat(updated["columnId"]).isEqualTo(board.x)
        assertThat(updated["position"]).isEqualTo(2)
        assertThat(updated["number"]).isEqualTo(3)
        assertThat(getBoard(token, board.id).cardsIn(board.y)).isEmpty()
    }

    // tests.md: be-cards A25
    @Test
    fun `labelIds replaces the whole set`() {
        val board = createBoard(token)
        val (bug, api, frontend) = createLabels("Bug", "api", "frontend")
        val card = createCard(board.id, board.x, "A")
        setLabels(board.id, card.id, bug, api)

        val updated = setLabels(board.id, card.id, api, frontend)

        assertThat(updated.labels).containsExactly(api, frontend)
        assertThat(getCard(board.id, card.id)).isEqualTo(updated)
    }

    // tests.md: be-cards A26
    @Test
    fun `empty labelIds removes all labels from the card and deletes none`() {
        val board = createBoard(token)
        val card = fullCard(board.id, board.x)
        val labels = listLabels()

        assertThat(setLabels(board.id, card.id).labels).isEmpty()

        assertThat(getCard(board.id, card.id).labels).isEmpty()
        assertThat(labels.size).isEqualTo(2)
        assertThat(listLabels()).isEqualTo(labels)
    }

    // tests.md: be-cards A27
    @Test
    fun `one label sent in lowercase and uppercase counts once`() {
        val board = createBoard(token)
        val bug = createLabel("Bug")
        val card = createCard(board.id, board.x, "A")

        val updated = updateCard(board.id, card.id, "labelIds" to listOf(bug.id, bug.id.uppercase()))

        assertThat(updated.labels).containsExactly(bug)
    }

    // tests.md: be-cards A28
    @Test
    fun `one label can be on cards of two boards`() {
        val bug = createLabel("Bug")
        val boards = listOf(createBoard(token, key = "AA"), createBoard(token, key = "BB"))
        val cards = boards.map { createCard(it.id, it.x, "A") }

        boards.zip(cards).forEach { (board, card) -> setLabels(board.id, card.id, bug) }

        boards.zip(cards).forEach { (board, card) ->
            assertThat(getCard(board.id, card.id).labels).containsExactly(bug)
        }
    }

    // tests.md: be-cards A29
    @Test
    fun `card takes 100 labels`() {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "A")
        val labels = (1..100).map { createLabel("Label $it") }

        val updated = setLabels(board.id, card.id, *labels.toTypedArray())

        assertThat(updated.labels.size).isEqualTo(100)
        assertThat(
            updated.labels
                .map { it.id }
                .toSet(),
        ).isEqualTo(labels.map { it.id }.toSet())
    }

    // tests.md: be-cards A30
    @Test
    fun `malformed entry of labelIds is reported by its index and nothing changes`() {
        val board = createBoard(token)
        val (bug, api, docs) = createLabels("Bug", "api", "docs")
        val card = createCard(board.id, board.x, "A")
        setLabels(board.id, card.id, bug)
        val before = getBoard(token, board.id)
        oneMinuteLater()

        patchCard(board.id, card.id, json("labelIds" to listOf(api.id, docs.id, "nope")))
            .assertFieldErrors(fieldError("labelIds[2]", "INVALID_FORMAT"))

        assertThat(getBoard(token, board.id)).isEqualTo(before)
    }

    // tests.md: be-cards A31
    @Test
    fun `null entry of labelIds is REQUIRED and the card keeps its label`() {
        val board = createBoard(token)
        val bug = createLabel("Bug")
        val card = createCard(board.id, board.x, "A")
        setLabels(board.id, card.id, bug)

        patchCard(board.id, card.id, """{"labelIds":[null]}""").assertFieldErrors(fieldError("labelIds[0]", "REQUIRED"))

        assertThat(getCard(board.id, card.id).labels).containsExactly(bug)
    }

    // tests.md: be-cards A32
    @Test
    fun `another user's label is NOT_FOUND and nothing changes`() {
        val annLabel = createLabel("Bug")
        val bob = bob()
        val board = createBoard(bob)
        val card = createCard(board.id, board.x, "A", bob)
        setLabels(board.id, card.id, createLabel("api", token = bob), token = bob)
        val before = getBoard(bob, board.id)
        oneMinuteLater()

        patchCard(board.id, card.id, json("title" to "X", "labelIds" to listOf(annLabel.id)), bob)
            .assertProblem(ErrorCode.NOT_FOUND)

        assertThat(getBoard(bob, board.id)).isEqualTo(before)
    }

    // tests.md: be-cards A33
    @Test
    fun `deleted label answers like a missing card`() {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "A")
        val label = createLabel("Bug")
        assertThat(deleteLabel(label.id).status).isEqualTo(204)

        val deletedLabel = patchCard(board.id, card.id, json("labelIds" to listOf(label.id)))
        val missingCard = patchCard(board.id, UNKNOWN_ID, """{"title":"X"}""")

        deletedLabel.assertProblem(ErrorCode.NOT_FOUND)
        missingCard.assertProblem(ErrorCode.NOT_FOUND)
        assertThat(deletedLabel.body).isEqualTo(missingCard.body)
    }

    // tests.md: be-cards A34
    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"title":"","labelIds":["$UNKNOWN_ID"]}""",
            """{"labelIds":["nope","$UNKNOWN_ID"]}""",
        ],
    )
    fun `unknown label wins over field errors`(body: String) {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "A")

        patchCard(board.id, card.id, body).assertProblem(ErrorCode.NOT_FOUND)
    }

    // tests.md: be-cards A104
    @ParameterizedTest
    @ValueSource(strings = ["\"<label ID>\"", "[123]", "[true]", "[[]]", "[{}]", "\"\"", "{}"])
    fun `labelIds of another type is MALFORMED_REQUEST and changes nothing`(labelIds: String) {
        val board = createBoard(token)
        val (bug, api) = createLabels("Bug", "api")
        val card = setLabels(board.id, createCard(board.id, board.x, "A").id, bug)

        val body = """{"labelIds":${labelIds.replace("<label ID>", api.id)}}"""
        val problem = patchCard(board.id, card.id, body).assertProblem(ErrorCode.MALFORMED_REQUEST)

        assertThat(problem.fieldErrors).isEmpty()
        assertThat(getCard(board.id, card.id)).isEqualTo(card)
    }

    // tests.md: be-cards A55
    @Test
    fun `same values again leave the card and the board alone`() {
        val board = createBoard(token)
        val card = fullCard(board.id, board.x, "Fix login")
        val before = getBoard(token, board.id)
        oneMinuteLater()

        val updated =
            updateCard(
                board.id,
                card.id,
                "title" to " Fix login ",
                "description" to card["description"],
                "labelIds" to
                    card.labels
                        .map { it.id }
                        .reversed(),
            )

        assertThat(updated).isEqualTo(card)
        assertThat(getBoard(token, board.id)).isEqualTo(before)
    }

    // tests.md: be-cards A56
    @Test
    fun `empty patch leaves the card and the board alone`() {
        val board = createBoard(token)
        val card = fullCard(board.id, board.x)
        val before = getBoard(token, board.id)
        oneMinuteLater()

        assertThat(updateCard(board.id, card.id)).isEqualTo(card)

        assertThat(getBoard(token, board.id)).isEqualTo(before)
    }

    // tests.md: be-cards A58
    @Test
    fun `one differing field of two moves the card's and the board's time`() {
        val board = createBoard(token)
        val card = createCard(board.id, board.x, "Fix login")
        val later = oneMinuteLater()

        val updated = updateCard(board.id, card.id, "title" to "Fix login", "description" to "New")

        assertThat(updated["updatedAt"]).isEqualTo(later)
        assertThat(getBoard(token, board.id)["updatedAt"]).isEqualTo(later)
    }

    // tests.md: be-cards A60
    @Test
    fun `label change moves the card's and the board's time and no column's`() {
        val board = createBoard(token)
        val (bug, api) = createLabels("Bug", "api")
        val card = createCard(board.id, board.x, "A")
        setLabels(board.id, card.id, bug)
        val later = oneMinuteLater()

        assertThat(setLabels(board.id, card.id, api)["updatedAt"]).isEqualTo(later)

        val after = getBoard(token, board.id)
        assertThat(after["updatedAt"]).isEqualTo(later)
        assertThat(after.columns.updatedTimes()).containsExactly(start, start, start)
    }
}
