package com.plcoding.cardigan

import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import com.plcoding.cardigan.common.domain.exception.ErrorCode
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.springframework.http.HttpMethod
import tools.jackson.databind.json.JsonMapper
import java.sql.Connection
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

enum class CardEndpoint { CREATE, GET, UPDATE, MOVE, DELETE }

/** Card and label requests, and the helpers that hold database locks and line up requests behind them. */
abstract class CardApiE2eTest : BoardApiE2eTest() {
    private val jsonMapper = JsonMapper.builder().build()
    private val executor: ExecutorService = Executors.newFixedThreadPool(12)

    protected lateinit var token: String

    @BeforeEach
    fun signInAnn() {
        token = signIn().token
    }

    @AfterEach
    fun stopExecutor() {
        executor.shutdownNow()
    }

    protected fun bob(): String = signIn("bob@example.com").token

    protected fun json(vararg fields: Pair<String, Any?>): String = jsonMapper.writeValueAsString(mapOf(*fields))

    protected val Json.x: String get() = column("To do").id
    protected val Json.y: String get() = column("In progress").id
    protected val Json.z: String get() = column("Done").id

    @Suppress("UNCHECKED_CAST")
    protected val Json.cards: List<Json> get() = this["cards"] as List<Json>

    @Suppress("UNCHECKED_CAST")
    protected val Json.labels: List<Json> get() = this["labels"] as List<Json>

    protected fun Json.cardsIn(columnId: String): List<Json> = columns.single { it.id == columnId }.cards

    protected fun Json.allCards(): List<Json> = columns.flatMap { it.cards }

    protected fun List<Json>.titlesAndPositions(): List<Pair<Any?, Any?>> = map { it["title"] to it["position"] }

    protected fun List<Json>.names(): List<Any?> = map { it["name"] }

    protected fun List<Json>.updatedTimes(): List<Any?> = map { it["updatedAt"] }

    protected fun cardPath(
        boardId: String,
        cardId: String,
    ): String = "/api/v1/boards/$boardId/cards/$cardId"

    protected fun postCard(
        boardId: String,
        columnId: String,
        json: String,
        token: String = this.token,
    ): HttpResult = post("/api/v1/boards/$boardId/columns/$columnId/cards", token, json)

    protected fun createCard(
        boardId: String,
        columnId: String,
        title: String,
        token: String = this.token,
    ): Json {
        val result = postCard(boardId, columnId, json("title" to title), token)
        assertThat(result.status, "create card $title").isEqualTo(201)
        return result.json()
    }

    protected fun createCards(
        boardId: String,
        columnId: String,
        vararg titles: String,
    ): List<Json> = titles.map { createCard(boardId, columnId, it) }

    protected fun requestCard(
        boardId: String,
        cardId: String,
        token: String = this.token,
    ): HttpResult = call(HttpMethod.GET, cardPath(boardId, cardId), token)

    protected fun getCard(
        boardId: String,
        cardId: String,
        token: String = this.token,
    ): Json {
        val result = requestCard(boardId, cardId, token)
        assertThat(result.status, "get card").isEqualTo(200)
        return result.json()
    }

    protected fun patchCard(
        boardId: String,
        cardId: String,
        json: String,
        token: String = this.token,
    ): HttpResult = patch(cardPath(boardId, cardId), token, json)

    /** A PATCH that must succeed. Returns the card. */
    protected fun updateCard(
        boardId: String,
        cardId: String,
        vararg fields: Pair<String, Any?>,
        token: String = this.token,
    ): Json {
        val result = patchCard(boardId, cardId, json(*fields), token)
        assertThat(result.status, "update card").isEqualTo(200)
        return result.json()
    }

    protected fun setLabels(
        boardId: String,
        cardId: String,
        vararg labels: Json,
        token: String = this.token,
    ): Json = updateCard(boardId, cardId, "labelIds" to labels.map { it.id }, token = token)

    protected fun postMove(
        boardId: String,
        cardId: String,
        json: String,
        token: String = this.token,
    ): HttpResult = post("${cardPath(boardId, cardId)}/move", token, json)

    /** [position] is written as it is, so it can be any JSON value. */
    protected fun moveCard(
        boardId: String,
        cardId: String,
        columnId: String,
        position: Any,
        token: String = this.token,
    ): HttpResult = postMove(boardId, cardId, """{"columnId":"$columnId","position":$position}""", token)

    protected fun deleteCard(
        boardId: String,
        cardId: String,
        token: String = this.token,
    ): HttpResult = delete(cardPath(boardId, cardId), token)

    protected fun createLabel(
        name: String,
        color: String = "RED",
        token: String = this.token,
    ): Json {
        val result = post(LABELS, token, json("name" to name, "color" to color))
        assertThat(result.status, "create label $name").isEqualTo(201)
        return result.json()
    }

    protected fun listLabels(token: String = this.token): List<Json> {
        val result = call(HttpMethod.GET, LABELS, token)
        assertThat(result.status, "list labels").isEqualTo(200)
        return result.json().labels
    }

    protected fun updateLabel(
        labelId: String,
        vararg fields: Pair<String, Any?>,
    ) {
        assertThat(patch("$LABELS/$labelId", token, json(*fields)).status, "update label").isEqualTo(200)
    }

    protected fun deleteLabel(
        labelId: String,
        token: String = this.token,
    ): HttpResult = delete("$LABELS/$labelId", token)

    /** A card with a description and two labels, which every placement change must keep. */
    protected fun fullCard(
        boardId: String,
        columnId: String,
        title: String = "Fix login",
    ): Json {
        val card = createCard(boardId, columnId, title)
        return updateCard(
            boardId,
            card.id,
            "description" to "Steps",
            "labelIds" to listOf(createLabel("Bug").id, createLabel("api").id),
        )
    }

    protected fun fieldError(
        field: String,
        code: String,
        vararg limits: Pair<String, Int>,
    ): Json = mapOf("field" to field, "code" to code, *limits)

    protected fun HttpResult.assertFieldErrors(vararg fieldErrors: Json) {
        assertThat(assertProblem(ErrorCode.VALIDATION_FAILED).fieldErrors).containsExactlyInAnyOrder(*fieldErrors)
    }

    protected fun createLabels(vararg names: String): List<Json> = names.map { createLabel(it) }

    protected fun storedCards(boardId: String): Int =
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM board_service.cards WHERE board_id = ?::uuid",
            Int::class.java,
            boardId,
        )!!

    protected fun start(request: () -> HttpResult): Future<HttpResult> = executor.submit(Callable { request() })

    protected fun Future<HttpResult>.result(): HttpResult = get(20, TimeUnit.SECONDS)

    /** Sends all requests at the same moment and returns the responses in order. */
    protected fun race(vararg requests: () -> HttpResult): List<HttpResult> {
        val barrier = CyclicBarrier(requests.size)
        return requests
            .map { request ->
                start {
                    barrier.await(10, TimeUnit.SECONDS)
                    request()
                }
            }.map { it.result() }
    }

    /** Locks one row of a `board_service` table until the returned handle is closed. */
    protected fun holdRowLock(
        table: String,
        id: String,
    ): HeldRowLock {
        val connection = checkNotNull(jdbcTemplate.dataSource).connection
        val lock = HeldRowLock(connection)
        try {
            connection.autoCommit = false
            connection.prepareStatement("SELECT 1 FROM board_service.$table WHERE id = ?::uuid FOR UPDATE").use {
                it.setString(1, id)
                check(it.executeQuery().next()) { "No row $id in $table" }
            }
        } catch (e: Exception) {
            lock.close()
            throw e
        }
        return lock
    }

    protected class HeldRowLock(
        private val connection: Connection,
    ) : AutoCloseable {
        override fun close() {
            connection.use {
                it.rollback()
                it.autoCommit = true
            }
        }
    }

    /**
     * Locks the row [id] of [table], sends [first], then [second] once the first waits for a lock,
     * runs [whileWaiting] once both wait, and releases the row.
     */
    protected fun lineUp(
        table: String,
        id: String,
        first: () -> HttpResult,
        second: () -> HttpResult,
        whileWaiting: () -> Unit = {},
    ): Pair<HttpResult, HttpResult> {
        val (firstResponse, secondResponse) =
            holdRowLock(table, id).use {
                val firstResponse = start(first)
                awaitWaiting(firstResponse)
                val secondResponse = start(second)
                awaitWaiting(firstResponse, secondResponse)
                whileWaiting()
                firstResponse to secondResponse
            }
        return firstResponse.result() to secondResponse.result()
    }

    /** Returns once as many database sessions as there are [requests] wait for a lock. */
    protected fun awaitWaiting(vararg requests: Future<HttpResult>) {
        await().atMost(Duration.ofSeconds(3)).pollInterval(Duration.ofMillis(20)).until {
            requests.any { it.isDone } || sessionsWaitingForALock() >= requests.size
        }
        requests.filter { it.isDone }.forEach { error("Answered before it waited for a lock: ${it.get()}") }
    }

    private fun sessionsWaitingForALock(): Int =
        jdbcTemplate.queryForObject(
            """
            SELECT count(*) FROM pg_stat_activity
            WHERE datname = current_database() AND wait_event_type = 'Lock'
            """,
            Int::class.java,
        )!!

    protected companion object {
        const val LABELS = "/api/v1/labels"
        const val UNKNOWN_ID = "0b6a1f43-58c2-4d0e-9a35-3f1c9e2b7d10"
    }
}
