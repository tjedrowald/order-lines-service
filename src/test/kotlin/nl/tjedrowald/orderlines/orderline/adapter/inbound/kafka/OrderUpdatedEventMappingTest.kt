package nl.tjedrowald.orderlines.orderline.adapter.inbound.kafka

import jakarta.validation.ConstraintViolationException
import jakarta.validation.Validation
import nl.tjedrowald.orderlines.generated.event.model.OrderUpdatedEvent
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.line
import nl.tjedrowald.orderlines.orderline.domain.model.OrderId
import nl.tjedrowald.orderlines.shared.messaging.ValidatingEventDeserializer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import tools.jackson.core.JacksonException
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.time.Instant

class OrderUpdatedEventMappingTest {
    private val events =
        ValidatingEventDeserializer(
            JsonMapper.builder().addModule(KotlinModule.Builder().build()).build(),
            Validation.buildDefaultValidatorFactory().validator,
        )

    @Test
    fun `GIVEN a valid event WHEN deserialized and mapped THEN it becomes a domain snapshot`() {
        val snapshot = events.deserialize(event(), OrderUpdatedEvent::class.java).toSnapshot()

        assertThat(snapshot.orderId).isEqualTo(OrderId("ORD-2026-0001"))
        assertThat(snapshot.occurredAt).isEqualTo(Instant.parse("2026-05-01T10:15:30Z"))
        assertThat(snapshot.changeId).isEqualTo("evt-1")
        assertThat(snapshot.lines).containsExactly(line(1, quantity = 2, unitPriceMinor = 24_900, sku = "SKU-CABLE"))
    }

    @Test
    fun `GIVEN an event without the lines field WHEN deserialized THEN it is rejected, because missing is not the same as empty`() {
        assertThatThrownBy { events.deserialize(event(lines = null), OrderUpdatedEvent::class.java) }
            .isInstanceOf(JacksonException::class.java)
    }

    @Test
    fun `GIVEN an event violating the schema WHEN deserialized THEN every violated path is named`() {
        val invalid = event(lines = "[${LINE_1.replace("\"quantity\": 2", "\"quantity\": 0").replace("\"EUR\"", "\"euro\"")}]")

        assertThatThrownBy { events.deserialize(invalid, OrderUpdatedEvent::class.java) }
            .isInstanceOf(ConstraintViolationException::class.java)
            .hasMessageContaining("data.lines[0].quantity")
            .hasMessageContaining("data.lines[0].unitPrice.currency")
    }

    @Test
    fun `GIVEN an event repeating a line number WHEN mapped THEN the domain rejects it`() {
        val event = events.deserialize(event(lines = "[$LINE_1, $LINE_1]"), OrderUpdatedEvent::class.java)

        assertThatThrownBy { event.toSnapshot() }.isInstanceOf(IllegalArgumentException::class.java)
    }

    private companion object {
        const val LINE_1 = """{ "lineNo": 1, "sku": "SKU-CABLE", "quantity": 2, "unitPrice": { "value": 24900, "currency": "EUR" } }"""

        /** An order-updated event as a producer would send it. [lines] is the raw JSON array, or null to leave the field out. */
        fun event(lines: String? = "[$LINE_1]"): String {
            val linesField = lines?.let { """, "lines": $it""" }.orEmpty()
            return """
                {
                  "header": { "eventId": "evt-1", "occurredAt": "2026-05-01T12:15:30+02:00", "source": "webshop" },
                  "data": { "orderId": "ORD-2026-0001"$linesField }
                }
            """.trimIndent()
        }
    }
}
