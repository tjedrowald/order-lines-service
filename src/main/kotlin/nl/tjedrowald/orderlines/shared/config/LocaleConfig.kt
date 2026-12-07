package nl.tjedrowald.orderlines.shared.config

import org.springframework.context.annotation.Configuration
import org.springframework.context.i18n.LocaleContextHolder
import java.util.Locale

/**
 * Validation messages end up in logs, dead-letter headers and problem details, read by engineers. Without this
 * they follow the JVM's locale, so the same event would be rejected in Dutch on one laptop and in English on
 * the next. A consumer thread has no request to take a locale from, so the framework default is what applies.
 * HTTP callers still get their Accept-Language, falling back to `spring.web.locale`.
 */
@Configuration
class LocaleConfig {
    init {
        LocaleContextHolder.setDefaultLocale(Locale.ENGLISH)
    }
}
