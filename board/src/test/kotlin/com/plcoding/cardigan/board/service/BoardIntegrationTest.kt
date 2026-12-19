package com.plcoding.cardigan.board.service

import assertk.Assert
import assertk.assertions.isInstanceOf
import assertk.assertions.prop
import com.plcoding.cardigan.board.BoardTestConfig
import com.plcoding.cardigan.board.domain.model.Board
import com.plcoding.cardigan.board.domain.model.BoardImport
import com.plcoding.cardigan.board.domain.model.BoardWithColumns
import com.plcoding.cardigan.board.domain.model.Card
import com.plcoding.cardigan.board.domain.model.Column
import com.plcoding.cardigan.board.domain.model.Label
import com.plcoding.cardigan.board.domain.repository.BoardRepository
import com.plcoding.cardigan.board.domain.repository.CardRepository
import com.plcoding.cardigan.board.domain.repository.ColumnRepository
import com.plcoding.cardigan.board.domain.repository.LabelRepository
import com.plcoding.cardigan.board.infra.database.repository.JpaBoardRepository
import com.plcoding.cardigan.board.infra.database.repository.JpaCardRepository
import com.plcoding.cardigan.board.infra.database.repository.JpaColumnRepository
import com.plcoding.cardigan.board.infra.database.repository.JpaLabelRepository
import com.plcoding.cardigan.common.DatabaseCleaner
import com.plcoding.cardigan.common.MutableClock
import com.plcoding.cardigan.common.PostgresTestConfig
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Makes one `save` call fail on purpose. */
class SaveFailure(
    private val entity: String,
) {
    private val savesUntilFailure = AtomicInteger()

    /** Lets the [n]th `save` call from now on throw, counted from 1. */
    fun failOnSave(n: Int) = savesUntilFailure.set(n)

    fun reset() = savesUntilFailure.set(0)

    fun onSave() = check(savesUntilFailure.getAndDecrement() != 1) { "$entity save failed on purpose" }
}

/** The real board adapter, with a switch that makes one `save` call fail. */
class FailingBoardRepository(
    private val delegate: JpaBoardRepository,
) : BoardRepository by delegate {
    val failure = SaveFailure("board")

    override fun save(board: Board): Board {
        failure.onSave()
        return delegate.save(board)
    }
}

/**
 * The real card adapter, with switches that make one `save` call or `insertAll` fail and hooks around
 * two reads and before `insertAll`.
 */
class FailingCardRepository(
    private val delegate: JpaCardRepository,
) : CardRepository by delegate {
    val failure = SaveFailure("card")

    @Volatile
    var afterFindAllByBoard: () -> Unit = {}

    @Volatile
    var beforeCountByBoards: () -> Unit = {}

    @Volatile
    var beforeInsertAll: () -> Unit = {}

    /** How many cards `insertAll` stores before it throws. Null never throws. */
    @Volatile
    var failInsertAllAfter: Int? = null

    fun reset() {
        failure.reset()
        beforeInsertAll = {}
        failInsertAllAfter = null
        afterFindAllByBoard = {}
        beforeCountByBoards = {}
    }

    override fun save(card: Card): Card {
        failure.onSave()
        return delegate.save(card)
    }

    override fun insertAll(cards: List<Card>) {
        beforeInsertAll()
        val stored = failInsertAllAfter ?: return delegate.insertAll(cards)
        delegate.insertAll(cards.take(stored))
        error("card insert failed on purpose")
    }

    override fun findAllByBoardId(boardId: UUID): List<Card> =
        delegate.findAllByBoardId(boardId).also { afterFindAllByBoard() }

    override fun countByBoardIds(boardIds: Collection<UUID>): Map<UUID, Int> {
        beforeCountByBoards()
        return delegate.countByBoardIds(boardIds)
    }
}

/** The real column adapter, with switches that make a `save` call or `insertAll` fail and a hook after one read. */
class FailingColumnRepository(
    private val delegate: JpaColumnRepository,
) : ColumnRepository by delegate {
    /** The number of the next `save` call that throws, counted from 1. Null never throws. */
    @Volatile
    var failOnSave: Int? = null

    @Volatile
    private var saves = 0

    @Volatile
    var failOnInsertAll = false

    @Volatile
    var afterFindAllByBoard: () -> Unit = {}

    fun reset() {
        failOnSave = null
        saves = 0
        failOnInsertAll = false
        afterFindAllByBoard = {}
    }

    override fun save(column: Column): Column {
        saves++
        check(saves != failOnSave) { "column save failed on purpose" }
        return delegate.save(column)
    }

    override fun insertAll(columns: List<Column>) {
        check(!failOnInsertAll) { "column insert failed on purpose" }
        delegate.insertAll(columns)
    }

    override fun findAllByBoardId(boardId: UUID): List<Column> =
        delegate.findAllByBoardId(boardId).also { afterFindAllByBoard() }
}

/** The real label adapter, with hooks after the two steps in which an import resolves its labels. */
class HookedLabelRepository(
    private val delegate: JpaLabelRepository,
) : LabelRepository by delegate {
    @Volatile
    var afterLockAllByNameKeys: () -> Unit = {}

    @Volatile
    var afterInsertAllUnlessNameUsed: () -> Unit = {}

    fun reset() {
        afterLockAllByNameKeys = {}
        afterInsertAllUnlessNameUsed = {}
    }

    override fun lockAllByNameKeysAndOwnerId(
        nameKeys: Set<String>,
        ownerId: UUID,
    ): List<Label> = delegate.lockAllByNameKeysAndOwnerId(nameKeys, ownerId).also { afterLockAllByNameKeys() }

    override fun insertAllUnlessNameUsed(labels: List<Label>) {
        delegate.insertAllUnlessNameUsed(labels)
        afterInsertAllUnlessNameUsed()
    }
}

@TestConfiguration(proxyBeanMethods = false)
class FailingRepositoriesConfig {
    @Bean
    @Primary
    fun failingColumnRepository(delegate: JpaColumnRepository) = FailingColumnRepository(delegate)

    @Bean
    @Primary
    fun failingBoardRepository(delegate: JpaBoardRepository) = FailingBoardRepository(delegate)

    @Bean
    @Primary
    fun failingCardRepository(delegate: JpaCardRepository) = FailingCardRepository(delegate)

    @Bean
    @Primary
    fun hookedLabelRepository(delegate: JpaLabelRepository) = HookedLabelRepository(delegate)
}

/**
 * Base of the module integration tests: the real services and adapters against Postgres. Subclasses
 * are `@SpringBootTest`s that set `cardigan.board.lock-timeout`.
 */
@Tag("integration")
@ActiveProfiles("test")
@Import(PostgresTestConfig::class, BoardTestConfig::class, FailingRepositoriesConfig::class)
abstract class BoardIntegrationTest {
    @Autowired
    protected lateinit var boardService: BoardService

    @Autowired
    protected lateinit var columnService: ColumnService

    @Autowired
    protected lateinit var cardService: CardService

    @Autowired
    protected lateinit var labelService: LabelService

    @Autowired
    protected lateinit var exportService: BoardExportService

    @Autowired
    protected lateinit var importService: BoardImportService

    @Autowired
    protected lateinit var boardRepository: BoardRepository

    @Autowired
    protected lateinit var columnRepository: ColumnRepository

    @Autowired
    protected lateinit var cardRepository: CardRepository

    @Autowired
    protected lateinit var labelRepository: LabelRepository

    @Autowired
    protected lateinit var failingColumns: FailingColumnRepository

    @Autowired
    protected lateinit var failingBoards: FailingBoardRepository

    @Autowired
    protected lateinit var failingCards: FailingCardRepository

    @Autowired
    protected lateinit var hookedLabels: HookedLabelRepository

    @Autowired
    protected lateinit var clock: MutableClock

    @Autowired
    protected lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var databaseCleaner: DatabaseCleaner

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    protected val owner: UUID = UUID.randomUUID()

    protected lateinit var executor: ExecutorService

    @BeforeEach
    fun setUpIntegration() {
        databaseCleaner.clean("board_service")
        failingColumns.reset()
        failingBoards.failure.reset()
        failingCards.reset()
        hookedLabels.reset()
        clock.set(START)
        executor = Executors.newFixedThreadPool(12)
    }

    @AfterEach
    fun tearDownIntegration() {
        executor.shutdownNow()
        executor.awaitTermination(10, TimeUnit.SECONDS)
    }

    /** Moves the shared clock forward. Synchronized, so it never runs backwards between threads. */
    protected fun tick(): Instant =
        synchronized(clock) {
            clock.advanceBy(Duration.ofMillis(1))
            clock.instant()
        }

    /** Runs [tasks] at the same moment on separate threads and returns each outcome, in order. */
    protected fun <T> race(tasks: List<() -> T>): List<Outcome<T>> {
        val barrier = CyclicBarrier(tasks.size)
        val futures =
            tasks.map { task ->
                executor.submit(
                    Callable {
                        barrier.await(10, TimeUnit.SECONDS)
                        outcomeOf(task)
                    },
                )
            }
        return futures.map { it.get(60, TimeUnit.SECONDS) }
    }

    /** The exception of an operation that failed. */
    protected fun Assert<Outcome<*>>.failure(): Assert<Exception> =
        isInstanceOf<Outcome.Failure>().prop(Outcome.Failure::exception)

    /** Runs [task] on another thread. */
    protected fun <T> start(task: () -> T): Future<Outcome<T>> = executor.submit(Callable { outcomeOf(task) })

    private fun <T> outcomeOf(task: () -> T): Outcome<T> =
        try {
            Outcome.Success(task())
        } catch (e: Exception) {
            Outcome.Failure(e)
        }

    /**
     * Holds the board's lock, starts [first], then [second] once the first waits for a lock, and
     * releases the board once both wait. So the first one gets the board before the second.
     */
    protected fun lineUp(
        boardId: UUID,
        first: () -> Unit,
        second: () -> Unit,
    ): Pair<Outcome<Unit>, Outcome<Unit>> {
        val lock = holdBoardLock(boardId)
        val outcomes =
            try {
                val firstOutcome = start(first)
                awaitWaiting(firstOutcome)
                val secondOutcome = start(second)
                awaitWaiting(firstOutcome, secondOutcome)
                listOf(firstOutcome, secondOutcome)
            } finally {
                lock.release()
            }
        return outcomes[0].get(10, TimeUnit.SECONDS) to outcomes[1].get(10, TimeUnit.SECONDS)
    }

    /** Returns once as many database sessions as there are [operations] wait for a lock. */
    protected fun awaitWaiting(vararg operations: Future<out Outcome<*>>) {
        await().atMost(Duration.ofSeconds(3)).pollInterval(Duration.ofMillis(20)).until {
            operations.any { it.isDone } || sessionsWaitingForALock() >= operations.size
        }
        operations.filter { it.isDone }.forEach { error("Ended before it waited for a lock: ${it.get()}") }
    }

    private fun sessionsWaitingForALock(): Int =
        jdbcTemplate.queryForObject(
            """
            SELECT count(*) FROM pg_stat_activity
            WHERE datname = current_database() AND wait_event_type = 'Lock'
            """,
            Int::class.java,
        )!!

    /** How one task of [race] ended. */
    sealed interface Outcome<out T> {
        data class Success<out T>(
            val value: T,
        ) : Outcome<T>

        data class Failure(
            val exception: Exception,
        ) : Outcome<Nothing>
    }

    /**
     * Opens a transaction on another thread that holds the row lock of the board until the returned
     * handle is released.
     */
    protected fun holdBoardLock(boardId: UUID): HeldLock =
        holdLock { checkNotNull(boardRepository.lockByIdAndOwner(boardId, owner)) }

    /** Like [holdBoardLock] for the row of a label. [strength] is `UPDATE` or `SHARE`. */
    protected fun holdLabelLock(
        labelId: UUID,
        strength: String,
    ): HeldLock =
        holdLock {
            val sql = "SELECT id FROM board_service.labels WHERE id = ? FOR $strength"
            check(jdbcTemplate.queryForList(sql, labelId).size == 1) { "No label $labelId" }
        }

    /**
     * Keeps a transaction open on another thread after it ran [lock], until the handle commits it with
     * `release` or undoes it with `rollback`.
     */
    protected fun holdLock(lock: () -> Unit): HeldLock {
        val rollback = AtomicBoolean()
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder =
            executor.submit {
                TransactionTemplate(transactionManager).executeWithoutResult { transaction ->
                    lock()
                    locked.countDown()
                    release.await(60, TimeUnit.SECONDS)
                    if (rollback.get()) transaction.setRollbackOnly()
                }
            }
        check(locked.await(10, TimeUnit.SECONDS)) { "Lock was not acquired" }
        return HeldLock(release, rollback, holder)
    }

    protected fun inTransaction(action: () -> Unit) {
        TransactionTemplate(transactionManager).executeWithoutResult { action() }
    }

    protected class HeldLock(
        private val release: CountDownLatch,
        private val rollback: AtomicBoolean,
        private val holder: Future<*>,
    ) {
        fun release() {
            release.countDown()
            holder.get(10, TimeUnit.SECONDS)
        }

        fun rollback() {
            rollback.set(true)
            release()
        }
    }

    /**
     * Starts an import that stops after it resolved its labels and stored its board and columns, until
     * the returned handle is released. Only the first import after this call stops.
     */
    protected fun pauseImport(file: BoardImport): PausedImport {
        val first = AtomicBoolean(true)
        val paused = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val fail = AtomicBoolean()
        failingCards.beforeInsertAll = {
            if (first.getAndSet(false)) {
                paused.countDown()
                check(resume.await(60, TimeUnit.SECONDS)) { "The paused import was never released" }
                check(!fail.get()) { "import failed on purpose" }
            }
        }
        val outcome = start { importService.importBoard(owner, file) }
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(20)).until {
            outcome.isDone || paused.count == 0L
        }
        if (outcome.isDone) error("Ended before it was paused: ${outcome.get()}")
        return PausedImport(outcome, resume, fail)
    }

    protected class PausedImport(
        private val outcome: Future<Outcome<BoardWithColumns>>,
        private val resume: CountDownLatch,
        private val fail: AtomicBoolean,
    ) {
        val isRunning: Boolean get() = !outcome.isDone

        fun release(): Outcome<BoardWithColumns> {
            resume.countDown()
            return outcome.get(10, TimeUnit.SECONDS)
        }

        /** Lets the import throw instead of going on. */
        fun releaseWithFailure(): Outcome<BoardWithColumns> {
            fail.set(true)
            return release()
        }
    }

    /** The number of rows in every table of the module, over all users. */
    protected fun rowCounts(): Map<String, Int> =
        listOf("boards", "columns", "cards", "card_labels", "labels").associateWith { table ->
            jdbcTemplate.queryForObject("SELECT count(*) FROM board_service.$table", Int::class.java)!!
        }

    /** Board, columns and cards as stored, for comparing the state before and after. */
    protected data class StoredBoard(
        val board: Board?,
        val columns: List<Column>,
        val cards: Set<Card>,
    )

    protected fun storedBoard(boardId: UUID): StoredBoard =
        StoredBoard(
            board = boardRepository.findByIdAndOwnerId(boardId, owner),
            columns = columnRepository.findAllByBoardId(boardId),
            cards =
                cardRepository
                    .findAllByBoardId(boardId)
                    .map { card -> card.copy(labels = card.labels.sortedBy { it.id.toString() }) }
                    .toSet(),
        )

    protected fun storedCard(card: Card): Card? = cardRepository.findByIdAndBoardId(card.id, card.boardId)

    /** Title and position of the column's cards in position order. */
    protected fun cardsOf(columnId: UUID): List<Pair<String, Int>> =
        cardRepository.findAllByColumnId(columnId).map { it.title to it.position }

    protected fun oneMinuteLater(): Instant {
        clock.advanceBy(Duration.ofMinutes(1))
        return clock.instant()
    }

    protected fun storedBoards(): Int =
        jdbcTemplate.queryForObject("SELECT count(*) FROM board_service.boards", Int::class.java)!!

    protected fun storedColumns(): Int =
        jdbcTemplate.queryForObject("SELECT count(*) FROM board_service.columns", Int::class.java)!!

    companion object {
        val START: Instant = Instant.parse("2026-11-15T09:15:30.123Z")
    }
}
