package nl.tjedrowald.orderlines.orderline.adapter.inbound.kafka

import io.micrometer.core.instrument.MeterRegistry
import nl.tjedrowald.orderlines.generated.event.model.OrderUpdatedEvent
import nl.tjedrowald.orderlines.orderline.domain.model.RecordOutcome
import nl.tjedrowald.orderlines.orderline.port.inbound.RecordOrderLinesUseCase
import nl.tjedrowald.orderlines.shared.messaging.ValidatingEventDeserializer
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.stereotype.Component

/**
 * Driving adapter for the `order-updated` event (see api/asyncapi.yaml). It only translates: deserialize and
 * validate against the contract, map to the domain snapshot, call the use case, report the outcome. What goes
 * wrong is classified by the shared error handler (see `KafkaConfig`):
 *
 * - malformed JSON, a schema violation or a broken business rule cannot succeed on retry, so the event goes
 *   straight to the dead-letter topic;
 * - anything else (database down, lock timeout) is retried with backoff, in place, which keeps the partition in
 *   order.
 */
@Component
class OrderUpdatedConsumer(
    private val recordOrderLines: RecordOrderLinesUseCase,
    private val events: ValidatingEventDeserializer,
    meterRegistry: MeterRegistry,
) {
    // Out-of-order delivery is expected now and then. A sudden rise is worth an alert: a producer clock or replay gone wrong.
    private val staleSnapshots = meterRegistry.counter("order_lines.snapshots.skipped_as_stale", "source", "kafka")

    @KafkaListener(id = "order-updated", topics = ["\${order-lines.kafka.order-updated-topic}"])
    fun onOrderUpdated(record: ConsumerRecord<String?, String>) {
        val event = events.deserialize(record.value(), OrderUpdatedEvent::class.java)
        MDC.putCloseable(MDC_ORDER_ID, event.data.orderId).use {
            // The key decides the partition and therefore the ordering. A producer that keys on something else
            // breaks that, so such an event is rejected rather than silently stored.
            require(record.key() == event.data.orderId) {
                "Message key '${record.key()}' does not match data.orderId '${event.data.orderId}'"
            }

            when (val outcome = recordOrderLines.record(event.toSnapshot())) {
                is RecordOutcome.Applied -> {
                    logger.info(
                        "Applied order-updated event {} from {} at {}: {} line(s) written, {} removed",
                        event.header.eventId,
                        event.header.source,
                        event.header.occurredAt,
                        outcome.written,
                        outcome.removed,
                    )
                }

                is RecordOutcome.SkippedAsStale -> {
                    staleSnapshots.increment()
                    logger.warn(
                        "Skipped order-updated event {} from {} at {}: a snapshot at {} was already applied",
                        event.header.eventId,
                        event.header.source,
                        event.header.occurredAt,
                        outcome.lastAppliedAt,
                    )
                }
            }
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(OrderUpdatedConsumer::class.java)
        const val MDC_ORDER_ID = "orderId"
    }
}
