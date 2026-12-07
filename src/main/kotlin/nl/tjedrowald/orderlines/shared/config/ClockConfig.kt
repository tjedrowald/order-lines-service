package nl.tjedrowald.orderlines.shared.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

@Configuration
class ClockConfig {
    /** Injected rather than called statically, so tests can control "now". */
    @Bean
    fun clock(): Clock = Clock.systemUTC()
}
