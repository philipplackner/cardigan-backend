package com.plcoding.cardigan.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import java.time.Clock
import java.time.Duration

@Configuration(proxyBeanMethods = false)
@EnableScheduling
class ApplicationConfig {
    /**
     * The only source of the current time. Ticks in whole milliseconds, so stored timestamps
     * equal the values sent to clients.
     */
    @Bean
    @Suppress("ForbiddenMethodCall") // the production clock is the one reader of the system time
    fun clock(): Clock = Clock.tick(Clock.systemUTC(), Duration.ofMillis(1))
}
