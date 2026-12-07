package nl.tjedrowald.orderlines.shared.messaging

import jakarta.validation.ConstraintViolationException
import org.apache.kafka.clients.admin.NewTopic
import org.apache.kafka.common.TopicPartition
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.kafka.config.TopicBuilder
import org.springframework.kafka.core.KafkaOperations
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer
import org.springframework.kafka.listener.DefaultErrorHandler
import org.springframework.util.backoff.ExponentialBackOff
import tools.jackson.core.JacksonException

@Configuration
class KafkaConfig(
    @param:Value("\${order-lines.kafka.order-updated-topic}") private val orderUpdatedTopic: String,
) {
    @Bean
    fun orderUpdatedTopic(): NewTopic = TopicBuilder.name(orderUpdatedTopic).partitions(PARTITIONS).build()

    @Bean
    fun orderUpdatedDeadLetterTopic(): NewTopic = TopicBuilder.name(orderUpdatedTopic + DLT_SUFFIX).partitions(1).build()

    /**
     * Error classification for every listener.
     *
     * Non-retryable: the event itself is wrong, so retrying would only block the partition. These go straight
     * to `<topic>.DLT`, keeping the original payload and the exception in headers so they can be inspected and
     * replayed.
     *
     * Retryable: anything else is assumed transient and retried in place with exponential backoff. Retrying in
     * place, rather than on a retry topic, keeps the partition in order, at the cost of pausing it meanwhile.
     */
    @Bean
    fun kafkaErrorHandler(template: KafkaOperations<Any, Any>): DefaultErrorHandler {
        val recoverer =
            DeadLetterPublishingRecoverer(template) { record, _ ->
                // A negative partition lets Kafka pick one, so the DLT does not need the source's partition count.
                TopicPartition(record.topic() + DLT_SUFFIX, -1)
            }
        val backOff =
            ExponentialBackOff(INITIAL_BACKOFF_MS, BACKOFF_MULTIPLIER).apply {
                maxInterval = MAX_BACKOFF_MS
                maxElapsedTime = MAX_ELAPSED_MS
            }
        return DefaultErrorHandler(recoverer, backOff).apply {
            addNotRetryableExceptions(
                JacksonException::class.java,
                ConstraintViolationException::class.java,
                IllegalArgumentException::class.java,
            )
        }
    }

    companion object {
        const val DLT_SUFFIX = ".DLT"
        private const val PARTITIONS = 3
        private const val INITIAL_BACKOFF_MS = 500L
        private const val BACKOFF_MULTIPLIER = 2.0
        private const val MAX_BACKOFF_MS = 10_000L
        private const val MAX_ELAPSED_MS = 60_000L
    }
}
