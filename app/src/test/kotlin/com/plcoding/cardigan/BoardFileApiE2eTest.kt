package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import org.springframework.http.HttpMethod
import java.sql.Connection

/** Export and import requests, and an open transaction that other requests run into. */
abstract class BoardFileApiE2eTest : CardApiE2eTest() {
    protected fun requestExport(
        boardId: String,
        token: String? = this.token,
    ): HttpResult = call(HttpMethod.GET, "/api/v1/boards/$boardId/export", token)

    protected fun exportBoard(
        boardId: String,
        token: String = this.token,
    ): HttpResult {
        val result = requestExport(boardId, token)
        assertThat(result.status, "export board").isEqualTo(200)
        return result
    }

    protected fun filePart(content: ByteArray) = BodyPart("file", content, "board.json", "application/json")

    protected fun importParts(
        vararg parts: BodyPart,
        token: String? = this.token,
        chunked: Boolean = false,
        path: String = IMPORT,
    ): HttpResult = sendMultipart(multipartBody(parts.toList()), token, chunked, path)

    protected fun sendMultipart(
        body: ByteArray,
        token: String? = this.token,
        chunked: Boolean = false,
        path: String = IMPORT,
        contentType: String = MULTIPART_FORM_DATA,
    ): HttpResult = raw("POST", path, token, body, chunked, mapOf("Content-Type" to contentType))

    protected fun importFile(
        file: ByteArray,
        key: String? = null,
        token: String? = this.token,
        path: String = IMPORT,
    ): HttpResult {
        val parts = listOfNotNull(filePart(file), key?.let { BodyPart("key", it) })
        return importParts(*parts.toTypedArray(), token = token, path = path)
    }

    protected fun importFile(
        file: String,
        key: String? = null,
        token: String? = this.token,
        path: String = IMPORT,
    ): HttpResult = importFile(file.toByteArray(), key, token, path)

    /** The board of an import that must succeed. */
    protected fun HttpResult.imported(): Json {
        assertThat(status, "import status").isEqualTo(201)
        return json()
    }

    protected fun HttpResult.assertInvalidFile() {
        assertThat(assertProblem(ErrorCode.INVALID_EXPORT_FILE).fieldErrors).isEmpty()
    }

    protected fun HttpResult.assertKeyAlreadyUsed() {
        assertThat(assertProblem(ErrorCode.CONFLICT).fieldErrors)
            .containsExactlyInAnyOrder(fieldError("key", "ALREADY_USED"))
    }

    /** The number of rows in every board table, over all users. */
    protected fun storedRows(): Map<String, Int> =
        listOf("boards", "columns", "cards", "card_labels", "labels").associateWith { table ->
            jdbcTemplate.queryForObject("SELECT count(*) FROM board_service.$table", Int::class.java)!!
        }

    /** Runs [request] and asserts that no table has more or fewer rows afterwards. */
    protected fun storingNothing(request: () -> HttpResult): HttpResult {
        val before = storedRows()
        val result = request()
        assertThat(storedRows(), "stored rows").isEqualTo(before)
        return result
    }

    /** What an export file says about a board, without IDs, positions and times. */
    protected fun contentOf(board: Json): Json =
        mapOf(
            "name" to board["name"],
            "key" to board["key"],
            "columns" to
                board.columns.map { column ->
                    column["name"] to
                        column.cards.map { card ->
                            CardContent(
                                number = card["number"],
                                title = card["title"],
                                description = card["description"],
                                labels = card.labels.map { "${it["name"]} ${it["color"]}" },
                            )
                        }
                },
        )

    protected data class CardContent(
        val number: Any?,
        val title: Any?,
        val description: Any?,
        val labels: List<String>,
    )

    /** The [contentOf] a board that was imported from file F. */
    protected fun contentOfF(
        key: String = "CRD",
        firstTitle: String = "Ship it",
        lastDescription: String = "a\nb",
    ): Json =
        mapOf(
            "name" to "Roadmap",
            "key" to key,
            "columns" to
                listOf(
                    "To do" to
                        listOf(
                            CardContent(109, firstTitle, "", emptyList()),
                            CardContent(3, "Fix login", "", listOf("Bug RED")),
                        ),
                    "Done" to listOf(CardContent(7, "Write docs", lastDescription, listOf("Bug RED", "Docs TEAL"))),
                ),
        )

    protected fun ownerId(token: String = this.token): String {
        val result = call(HttpMethod.GET, "/api/v1/users/me", token)
        assertThat(result.status, "current user").isEqualTo(200)
        return result.json().id
    }

    /** Runs one statement in a transaction that stays open until it is committed, rolled back or closed. */
    protected fun openTransaction(
        sql: String,
        vararg args: Any,
    ): OpenTransaction {
        val transaction = OpenTransaction(checkNotNull(jdbcTemplate.dataSource).connection)
        try {
            transaction.run(sql, args)
        } catch (e: Exception) {
            transaction.close()
            throw e
        }
        return transaction
    }

    protected class OpenTransaction(
        private val connection: Connection,
    ) : AutoCloseable {
        private var ended = false

        fun run(
            sql: String,
            args: Array<out Any>,
        ) {
            connection.autoCommit = false
            connection.prepareStatement(sql).use { statement ->
                args.forEachIndexed { index, arg -> statement.setObject(index + 1, arg) }
                check(statement.executeUpdate() == 1) { "Expected one changed row: $sql" }
            }
        }

        fun commit() = end { connection.commit() }

        fun rollback() = end { connection.rollback() }

        override fun close() {
            if (!ended) rollback()
        }

        private fun end(action: () -> Unit) {
            ended = true
            connection.use {
                action()
                it.autoCommit = true
            }
        }
    }

    protected fun insertLabelInOpenTransaction(
        id: String,
        name: String,
        color: String = "BLUE",
    ): OpenTransaction =
        openTransaction(
            """
            INSERT INTO board_service.labels (id, owner_id, name, name_key, color, created_at, updated_at)
            VALUES (?::uuid, ?::uuid, ?, ?, ?, now(), now())
            """,
            id,
            ownerId(),
            name,
            name.lowercase(),
            color,
        )

    protected fun insertBoardInOpenTransaction(key: String = "CRD"): OpenTransaction =
        openTransaction(INSERT_BOARD, UNKNOWN_ID, ownerId(), "Other", key)

    protected companion object {
        const val IMPORT = "/api/v1/boards/import"
        const val INSERT_BOARD =
            """
            INSERT INTO board_service.boards (id, owner_id, name, key, created_at, updated_at)
            VALUES (?::uuid, ?::uuid, ?, ?, now(), now())
            """
    }
}
