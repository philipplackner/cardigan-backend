package com.plcoding.cardigan.board.infra.database.repository

import jakarta.persistence.EntityManager
import java.time.Duration

/**
 * Limits how long each following query of the current transaction waits for a lock. A query that
 * reaches [timeout] fails.
 */
fun EntityManager.limitLockWait(timeout: Duration) {
    // why: Postgres has no FOR UPDATE WAIT n, so the JPA lock timeout hint can't bound the wait.
    // SET LOCAL takes no bind parameter; the value is a number from config.
    createNativeQuery("SET LOCAL lock_timeout = '${timeout.toMillis()}ms'").executeUpdate()
}
