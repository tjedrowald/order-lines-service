package nl.tjedrowald.orderlines.orderline

import io.micrometer.core.instrument.MeterRegistry
import nl.tjedrowald.orderlines.AbstractIntegrationTest
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.line
import nl.tjedrowald.orderlines.orderline.domain.model.OrderId
import nl.tjedrowald.orderlines.orderline.port.inbound.GetOrderLinesUseCase
import org.apache.kafka.clients.consumer.Consumer
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.atMost
import org.awaitility.kotlin.await
import org.awaitility.kotlin.untilAsserted
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.kafka.core.ConsumerFactory
import org.springframework.kafka.core.KafkaTemplate
import java.time.Duration
import java.util.UUID

/** The Kafka adapter end to end: publish to the real topic, observe the database and the dead-letter topic. */
class OrderUpdatedKafkaIntegrationTest : AbstractIntegrationTest() {
    @Autowired
    private lateinit var kafkaTemplate: KafkaTemplate<String, String>

    @Autowired
    private lateinit var consumerFactory: ConsumerFactory<String, String>

    @Autowired
    private lateinit var getOrderLines: GetOrderLinesUseCase

    @Autowired
    private lateinit var meterRegistry: MeterRegistry

    @Value("\${order-lines.kafka.order-updated-topic}")
    private lateinit var topic: String

    @Test
    fun `GIVEN a valid event WHEN published THEN its lines are stored`() {
        val orderId = uniqueOrderId()

        publish(orderId, event(orderId, occurredAt = "2026-05-01T10:00:00Z", lines = LINE_1))

        await atMost TIMEOUT untilAsserted {
            assertThat(getOrderLines.get(OrderId(orderId))?.lines).containsExactly(line(1, sku = "SKU-CABLE", unitPriceMinor = 24_900))
        }
    }

    @Test
    fun `GIVEN a newer event was consumed WHEN an older one follows THEN the newer one stays`() {
        val orderId = uniqueOrderId()
        val skippedBefore = staleSkips()

        publish(orderId, event(orderId, occurredAt = "2026-05-01T11:00:00Z", lines = LINE_1))
        publish(orderId, event(orderId, occurredAt = "2026-05-01T10:00:00Z", lines = "$LINE_1, $LINE_2"))

        await atMost TIMEOUT untilAsserted { assertThat(staleSkips() - skippedBefore).isEqualTo(1.0) }
        assertThat(getOrderLines.get(OrderId(orderId))!!.lines.map { it.lineNo }).containsExactly(1)
    }

    @Test
    fun `GIVEN an event violating the contract WHEN published THEN it goes to the dead-letter topic and nothing is stored`() {
        val orderId = uniqueOrderId()
        val invalid = event(orderId, occurredAt = "2026-05-01T10:00:00Z", lines = LINE_1.replace("\"quantity\": 1", "\"quantity\": 0"))

        publish(orderId, invalid)

        val deadLetter = awaitDeadLetter(orderId)
        assertThat(deadLetter.value()).isEqualTo(invalid)
        assertThat(String(deadLetter.headers().lastHeader("kafka_dlt-exception-cause-fqcn").value()))
            .isEqualTo("jakarta.validation.ConstraintViolationException")
        assertThat(getOrderLines.get(OrderId(orderId))).isNull()
    }

    @Test
    fun `GIVEN an event keyed on something other than its order id WHEN published THEN it goes to the dead-letter topic`() {
        val orderId = uniqueOrderId()

        publish(key = "SOMETHING-ELSE-$orderId", payload = event(orderId, occurredAt = "2026-05-01T10:00:00Z", lines = LINE_1))

        val deadLetter = awaitDeadLetter("SOMETHING-ELSE-$orderId")
        assertThat(String(deadLetter.headers().lastHeader("kafka_dlt-exception-cause-fqcn").value()))
            .isEqualTo("java.lang.IllegalArgumentException")
    }

    private fun publish(
        key: String,
        payload: String,
    ) {
        kafkaTemplate.send(topic, key, payload).get()
    }

    private fun awaitDeadLetter(key: String) = consumerFactory.createConsumer("dlt-reader-${UUID.randomUUID()}", null).use { consumer: Consumer<String, String> ->
        consumer.subscribe(listOf("$topic.DLT"))
        val deadline = System.nanoTime() + TIMEOUT.toNanos()
        generateSequence { consumer.poll(Duration.ofMillis(500)).toList() }
            .takeWhile { System.nanoTime() < deadline }
            .flatten()
            .first { it.key() == key }
    }

    private fun staleSkips(): Double = meterRegistry.counter("order_lines.snapshots.skipped_as_stale", "source", "kafka").count()

    private fun uniqueOrderId() = "ORD-${UUID.randomUUID().toString().take(8).uppercase()}"

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(30)
        const val LINE_1 = """{ "lineNo": 1, "sku": "SKU-CABLE", "quantity": 1, "unitPrice": { "value": 24900, "currency": "EUR" } }"""
        const val LINE_2 = """{ "lineNo": 2, "sku": "SKU-WALLBOX", "quantity": 1, "unitPrice": { "value": 89900, "currency": "EUR" } }"""

        fun event(
            orderId: String,
            occurredAt: String,
            lines: String,
            eventId: String = UUID.randomUUID().toString(),
        ) = """
            {
              "header": { "eventId": "$eventId", "occurredAt": "$occurredAt", "source": "integration-test" },
              "data": { "orderId": "$orderId", "lines": [$lines] }
            }
        """.trimIndent()
    }
}
