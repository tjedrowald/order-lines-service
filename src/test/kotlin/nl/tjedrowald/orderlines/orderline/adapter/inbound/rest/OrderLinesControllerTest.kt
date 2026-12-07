package nl.tjedrowald.orderlines.orderline.adapter.inbound.rest

import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.ORDER_ID
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.T1
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.line
import nl.tjedrowald.orderlines.orderline.domain.model.OrderId
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLines
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLinesSnapshot
import nl.tjedrowald.orderlines.orderline.domain.model.RecordOutcome
import nl.tjedrowald.orderlines.orderline.port.inbound.GetOrderLinesUseCase
import nl.tjedrowald.orderlines.orderline.port.inbound.RecordOrderLinesUseCase
import nl.tjedrowald.orderlines.shared.rest.ProblemDetailsAdvice
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.json.JsonCompareMode
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@WebMvcTest(OrderLinesController::class)
@Import(OrderLinesControllerTest.Fakes::class, ProblemDetailsAdvice::class)
class OrderLinesControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var fakes: Fakes

    @BeforeEach
    fun reset() {
        fakes.stored = null
        fakes.staleSince = null
        fakes.recorded.clear()
    }

    @Test
    fun `GIVEN stored lines WHEN read THEN lines, line totals and totals per currency are returned`() {
        fakes.stored = OrderLines(ORDER_ID, listOf(line(1, quantity = 2, unitPriceMinor = 1_999), line(2)), T1)

        mockMvc.get("/orders/ORD-1/lines").andExpect {
            status { isOk() }
            content {
                json(
                    """
                    {
                      "orderId": "ORD-1",
                      "lines": [
                        { "lineNo": 1, "sku": "SKU-1", "quantity": 2,
                          "unitPrice": { "value": 1999, "currency": "EUR" }, "lineTotal": { "value": 3998, "currency": "EUR" } },
                        { "lineNo": 2, "sku": "SKU-2", "quantity": 1,
                          "unitPrice": { "value": 1000, "currency": "EUR" }, "lineTotal": { "value": 1000, "currency": "EUR" } }
                      ],
                      "totals": [ { "value": 4998, "currency": "EUR" } ],
                      "lastChangedAt": "2026-05-01T10:00:00Z"
                    }
                    """,
                    JsonCompareMode.STRICT,
                )
            }
        }
    }

    @Test
    fun `GIVEN no stored lines WHEN read THEN 404 problem details`() {
        mockMvc.get("/orders/ORD-404/lines").andExpect {
            status { isNotFound() }
            content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
            jsonPath("$.detail") { value("No lines are stored for order ORD-404") }
        }
    }

    @Test
    fun `GIVEN an order id that violates the contract WHEN read THEN 400 problem details`() {
        mockMvc.get("/orders/not-valid/lines").andExpect {
            status { isBadRequest() }
            content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
        }
    }

    @Test
    fun `GIVEN a replacement WHEN put THEN it is recorded as a snapshot timed by the server clock`() {
        mockMvc
            .put("/orders/ORD-1/lines") {
                contentType = MediaType.APPLICATION_JSON
                content = """{ "lines": [ { "lineNo": 1, "sku": "SKU-1", "quantity": 1, "unitPrice": { "value": 1000, "currency": "EUR" } } ] }"""
            }.andExpect { status { isNoContent() } }

        val recorded = fakes.recorded.single()
        assertThat(recorded.orderId).isEqualTo(ORDER_ID)
        assertThat(recorded.lines).containsExactly(line(1))
        assertThat(recorded.occurredAt).isEqualTo(NOW)
        assertThat(recorded.changeId).startsWith("api-")
    }

    @Test
    fun `GIVEN a newer change is already stored WHEN a replacement is put THEN 409 problem details`() {
        fakes.staleSince = Instant.parse("2026-05-01T14:00:00Z")

        mockMvc
            .put("/orders/ORD-1/lines") {
                contentType = MediaType.APPLICATION_JSON
                content = """{ "lines": [] }"""
            }.andExpect {
                status { isConflict() }
                content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
                jsonPath("$.detail") { value(org.hamcrest.Matchers.containsString("2026-05-01T14:00:00Z")) }
            }
    }

    @Test
    fun `GIVEN a replacement violating the contract WHEN put THEN 400 problem details and nothing is recorded`() {
        mockMvc
            .put("/orders/ORD-1/lines") {
                contentType = MediaType.APPLICATION_JSON
                content = """{ "lines": [ { "lineNo": 1, "sku": "SKU-1", "quantity": 0, "unitPrice": { "value": 1000, "currency": "EUR" } } ] }"""
            }.andExpect {
                status { isBadRequest() }
                content { contentType(MediaType.APPLICATION_PROBLEM_JSON) }
                jsonPath("$.detail") { value("lines[0].quantity must be greater than or equal to 1") }
            }

        assertThat(fakes.recorded).isEmpty()
    }

    @Test
    fun `GIVEN a replacement repeating a line number WHEN put THEN 400 problem details naming the rule`() {
        val line = """{ "lineNo": 1, "sku": "SKU-1", "quantity": 1, "unitPrice": { "value": 1000, "currency": "EUR" } }"""
        mockMvc
            .put("/orders/ORD-1/lines") {
                contentType = MediaType.APPLICATION_JSON
                content = """{ "lines": [ $line, $line ] }"""
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.detail") { value("Snapshot of order ORD-1 repeats line number(s) [1]") }
            }
    }

    @TestConfiguration
    class Fakes :
        GetOrderLinesUseCase,
        RecordOrderLinesUseCase {
        var stored: OrderLines? = null
        var staleSince: Instant? = null
        val recorded = mutableListOf<OrderLinesSnapshot>()

        override fun get(orderId: OrderId): OrderLines? = stored?.takeIf { it.orderId == orderId }

        override fun record(snapshot: OrderLinesSnapshot): RecordOutcome {
            recorded += snapshot
            return staleSince?.let { RecordOutcome.SkippedAsStale(it) }
                ?: RecordOutcome.Applied(written = snapshot.lines.size, removed = 0)
        }

        @Bean
        fun clock(): Clock = Clock.fixed(NOW, ZoneOffset.UTC)
    }

    private companion object {
        val NOW: Instant = Instant.parse("2026-05-01T13:00:00Z")
    }
}
