package nl.tjedrowald.orderlines.orderline

import nl.tjedrowald.orderlines.orderline.domain.model.Money
import nl.tjedrowald.orderlines.orderline.domain.model.OrderId
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLine
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLinesSnapshot
import java.time.Instant

object OrderLineFixtures {
    val ORDER_ID = OrderId("ORD-1")
    val T1: Instant = Instant.parse("2026-05-01T10:00:00Z")
    val T2: Instant = Instant.parse("2026-05-01T11:00:00Z")
    val T3: Instant = Instant.parse("2026-05-01T12:00:00Z")

    fun line(
        lineNo: Int,
        quantity: Int = 1,
        unitPriceMinor: Long = 1_000,
        currency: String = "EUR",
        sku: String = "SKU-$lineNo",
    ) = OrderLine(lineNo = lineNo, sku = sku, quantity = quantity, unitPrice = Money.of(unitPriceMinor, currency))

    fun snapshot(
        occurredAt: Instant,
        vararg lines: OrderLine,
        orderId: OrderId = ORDER_ID,
        changeId: String = "evt-$occurredAt",
    ) = OrderLinesSnapshot(orderId = orderId, lines = lines.toList(), occurredAt = occurredAt, changeId = changeId)
}
