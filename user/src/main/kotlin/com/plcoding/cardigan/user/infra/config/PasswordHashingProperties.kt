package com.plcoding.cardigan.user.infra.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * @property bcryptCost the BCrypt cost factor (log rounds), 4 to 31.
 * @property maxConcurrentHashes how many BCrypt computations may run at once. Further requests wait.
 * @property hashWaitTimeout how long a request waits for its turn before it fails as rate limited.
 */
@ConfigurationProperties("cardigan.user.auth")
data class PasswordHashingProperties(
    val bcryptCost: Int = 12,
    val maxConcurrentHashes: Int = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1),
    val hashWaitTimeout: Duration = Duration.ofSeconds(DEFAULT_HASH_WAIT_TIMEOUT_SECONDS),
) {
    init {
        require(bcryptCost in MIN_BCRYPT_COST..MAX_BCRYPT_COST) {
            "bcrypt-cost must be between $MIN_BCRYPT_COST and $MAX_BCRYPT_COST"
        }
        require(maxConcurrentHashes > 0) { "max-concurrent-hashes must be positive" }
        require(hashWaitTimeout.isPositive) { "hash-wait-timeout must be positive" }
    }
}

private const val MIN_BCRYPT_COST = 4
private const val MAX_BCRYPT_COST = 31
private const val DEFAULT_HASH_WAIT_TIMEOUT_SECONDS = 5L
