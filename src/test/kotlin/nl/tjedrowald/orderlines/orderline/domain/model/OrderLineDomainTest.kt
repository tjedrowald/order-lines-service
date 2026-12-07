package nl.tjedrowald.orderlines.orderline.domain.model

import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.ORDER_ID
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.T1
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.line
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.snapshot
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class OrderLineDomainTest {
    @Test
    fun `GIVEN a snapshot repeating a line number WHEN created THEN it is rejected`() {
        assertThatThrownBy { snapshot(T1, line(1), line(2), line(1)) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("repeats line number(s) [1]")
    }

    @Test
    fun `GIVEN an empty snapshot WHEN created THEN it is valid, meaning the order has no lines`() {
        assertThat(snapshot(T1).lineNos).isEmpty()
    }

    @Test
    fun `GIVEN a line WHEN its total is asked THEN it is unit price times quantity in minor units`() {
        assertThat(line(1, quantity = 3, unitPriceMinor = 1_999).lineTotal).isEqualTo(Money.of(5_997, "EUR"))
    }

    @Test
    fun `GIVEN lines in two currencies WHEN totals are asked THEN there is one total per currency`() {
        val orderLines =
            OrderLines(
                orderId = ORDER_ID,
                lines = listOf(line(1, quantity = 2, unitPriceMinor = 500), line(2, unitPriceMinor = 250), line(3, currency = "SEK")),
                lastChangedAt = T1,
            )

        assertThat(orderLines.totals).containsExactly(Money.of(1_250, "EUR"), Money.of(1_000, "SEK"))
    }

    @Test
    fun `GIVEN amounts in different currencies WHEN added THEN it is rejected`() {
        assertThatThrownBy { Money.of(1, "EUR") + Money.of(1, "USD") }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `GIVEN an unknown currency code WHEN money is created THEN it is rejected`() {
        assertThatThrownBy { Money.of(1, "XYZ") }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `GIVEN an order id with lower-case characters WHEN created THEN it is rejected`() {
        assertThatThrownBy { OrderId("ord-1") }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
