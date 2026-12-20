package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isNull
import com.plcoding.cardigan.common.BOARD_FILE
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.http.ContentDisposition
import org.springframework.http.MediaType
import java.time.Duration
import java.time.Instant
import java.util.UUID

class BoardExportE2eTest : BoardFileApiE2eTest() {
    private val HttpResult.disposition: ContentDisposition
        get() = ContentDisposition.parse(checkNotNull(headers.getFirst("Content-Disposition")))

    private fun signInBobAt(instant: String) {
        clock.set(Instant.parse(instant))
        token = bob()
    }

    // tests.md: be-import-export A01
    @Test
    fun `export is a JSON download named after the key and the date`() {
        signInBobAt("2026-11-04T10:00:00Z")
        val board = createBoard(token)
        assertThat(delete("/api/v1/boards/${board.id}/columns/${board.z}", token).status).isEqualTo(204)
        val card = createCard(board.id, board.x, "Fix login")
        createCard(board.id, board.y, "Ship it")
        setLabels(board.id, card.id, createLabel("Bug"))

        val result = exportBoard(board.id)

        val contentType = MediaType.parseMediaType(checkNotNull(result.contentType))
        assertThat("${contentType.type}/${contentType.subtype}").isEqualTo("application/json")
        assertThat(result.disposition.type).isEqualTo("attachment")
        assertThat(result.disposition.filename).isEqualTo("CRD-2026-11-04.json")
        assertThat(result.json()["format"]).isEqualTo("cardigan.board")
    }

    // tests.md: be-import-export A02
    @Test
    fun `file has exactly the documented fields in the documented order`() {
        signInBobAt("2026-11-20T10:00:00Z")
        val frontend = createLabel("frontend", "LIME")
        val bug = createLabel("Bug", "RED")
        val api = createLabel("api", "TEAL")
        createLabel("unused", "PINK")
        val board = boardAbc(token)
        val (a, _, c) = board.columns.map { it.id }
        val (one, two, three) = createCards(board.id, a, "One", "Two", "Three")
        setLabels(board.id, one.id, frontend, bug, api)
        updateCard(board.id, two.id, "description" to "a\nb")
        assertThat(move(token, board.id, c, 0).status).isEqualTo(200)
        assertThat(moveCard(board.id, three.id, a, 0).status).isEqualTo(200)
        oneMinuteLater()
        updateCard(board.id, three.id, "title" to "Third")
        oneMinuteLater()

        val file = exportBoard(board.id).json()

        assertThat(file).isEqualTo(
            mapOf(
                "format" to "cardigan.board",
                "formatVersion" to 1,
                "exportedAt" to "2026-11-20T10:02:00.000Z",
                "board" to
                    mapOf(
                        "name" to "Roadmap",
                        "key" to "CRD",
                        "labels" to
                            listOf(
                                mapOf("name" to "api", "color" to "TEAL"),
                                mapOf("name" to "Bug", "color" to "RED"),
                                mapOf("name" to "frontend", "color" to "LIME"),
                            ),
                        "columns" to
                            listOf(
                                mapOf("name" to "C", "cards" to emptyList<Any>()),
                                mapOf(
                                    "name" to "A",
                                    "cards" to
                                        listOf(
                                            fileCard(3, "Third", updatedAt = "2026-11-20T10:01:00.000Z"),
                                            fileCard(1, "One", labels = listOf("api", "Bug", "frontend")),
                                            fileCard(2, "Two", description = "a\nb"),
                                        ),
                                ),
                                mapOf("name" to "B", "cards" to emptyList<Any>()),
                            ),
                    ),
            ),
        )
    }

    private fun fileCard(
        number: Int,
        title: String,
        description: String = "",
        labels: List<String> = emptyList(),
        updatedAt: String = "2026-11-20T10:00:00.000Z",
    ): Json =
        mapOf(
            "number" to number,
            "title" to title,
            "description" to description,
            "labels" to labels,
            "createdAt" to "2026-11-20T10:00:00.000Z",
            "updatedAt" to updatedAt,
        )

    // tests.md: be-import-export A03
    @Test
    fun `board without columns exports two empty arrays`() {
        val board = createBoard(token)
        board.columns.forEach { column ->
            assertThat(delete("/api/v1/boards/${board.id}/columns/${column.id}", token).status).isEqualTo(204)
        }

        val file = exportBoard(board.id).json()

        assertThat(file["board"]).isEqualTo(
            mapOf(
                "name" to "Roadmap",
                "key" to "CRD",
                "labels" to emptyList<Any>(),
                "columns" to emptyList<Any>(),
            ),
        )
    }

    // tests.md: be-import-export A04
    @Test
    fun `file name and exportedAt change together at midnight UTC`() {
        signInBobAt("2026-11-04T23:59:59.999Z")
        val board = createBoard(token)

        val before = exportBoard(board.id)
        clock.advanceBy(Duration.ofMillis(1))
        val after = exportBoard(board.id)

        mapOf(before to "2026-11-04", after to "2026-11-05").forEach { (result, date) ->
            assertThat(result.disposition.filename).isEqualTo("CRD-$date.json")
            assertThat((result.json()["exportedAt"] as String).take(10)).isEqualTo(date)
        }
    }

    // tests.md: be-import-export A05
    @Test
    fun `export changes nothing`() {
        val board = createBoard(token)
        fullCard(board.id, board.x)
        val before = Triple(getBoard(token, board.id), listBoards(token), listLabels())
        oneMinuteLater()

        exportBoard(board.id)

        assertThat(Triple(getBoard(token, board.id), listBoards(token), listLabels())).isEqualTo(before)
    }

    // tests.md: be-import-export A06
    @Test
    fun `a board that isn't the user's own and a malformed ID are the same 404`() {
        val annsBoard = createBoard(token)
        val bob = bob()
        val ownId = "0c7a1f43-58c2-4d0e-9a35-3f1c9e2b7d10"
        jdbcTemplate.update(INSERT_BOARD, ownId, ownerId(bob), "Own", "OWN")

        val results =
            listOf(annsBoard.id, UUID.randomUUID().toString(), "abc", ownId.drop(1)).map { requestExport(it, bob) }

        results.forEach { result ->
            result.assertProblem(ErrorCode.NOT_FOUND)
            assertThat(result.headers.getFirst("Content-Disposition")).isNull()
        }
        assertThat(results.map { it.json() }.toSet()).hasSize(1)
    }

    // tests.md: be-import-export A07
    @Test
    fun `export without a token is 401`() {
        val board = createBoard(token)

        requestExport(board.id, token = null).assertProblem(ErrorCode.UNAUTHENTICATED)
    }

    // tests.md: be-import-export A08
    @ParameterizedTest
    @ValueSource(ints = [0, 6_000_000])
    fun `import without a token is 401, whatever its size`(size: Int) {
        val file = if (size == 0) BOARD_FILE.toByteArray() else fileOfSize(size)

        storingNothing { importFile(file, token = null) }.assertProblem(ErrorCode.UNAUTHENTICATED)
    }

    // tests.md: be-import-export A09
    @Test
    fun `board over every import limit exports completely`() {
        val board = createBoard(token)
        val owner = ownerId()
        jdbcTemplate.update(
            """
            INSERT INTO board_service.labels (id, owner_id, name, name_key, color, created_at, updated_at)
            SELECT gen_random_uuid(), ?::uuid, 'L' || i, 'l' || i, 'RED', now(), now() FROM generate_series(1, 5) i
            """,
            owner,
        )
        jdbcTemplate.update(
            """
            INSERT INTO board_service.cards
                (id, board_id, column_id, number, title, description, position, created_at, updated_at)
            SELECT gen_random_uuid(), ?::uuid, ?::uuid, i, 'Card ' || i, repeat('x', 3000), i - 1, now(), now()
            FROM generate_series(1, 2001) i
            """,
            board.id,
            board.x,
        )
        jdbcTemplate.update(
            """
            INSERT INTO board_service.card_labels (card_id, label_id)
            SELECT c.id, l.id FROM board_service.cards c CROSS JOIN board_service.labels l
            """,
        )

        val result = exportBoard(board.id)

        assertThat(
            result.body
                .toByteArray()
                .size,
        ).isGreaterThan(5_242_880)
        val cards = boardOf(result).columns.flatMap { it.cards }
        assertThat(cards).hasSize(2_001)
        assertThat(cards.map { (it["labels"] as List<*>).size }.toSet()).isEqualTo(setOf(5))
    }

    @Suppress("UNCHECKED_CAST")
    private fun boardOf(result: HttpResult): Json = result.json()["board"] as Json
}
