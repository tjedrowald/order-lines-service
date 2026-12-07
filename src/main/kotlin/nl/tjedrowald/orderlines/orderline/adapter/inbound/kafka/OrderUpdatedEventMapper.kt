package nl.tjedrowald.orderlines.orderline.adapter.inbound.kafka

import nl.tjedrowald.orderlines.generated.event.model.EventOrderLine
import nl.tjedrowald.orderlines.generated.event.model.OrderUpdatedEvent
import nl.tjedrowald.orderlines.orderline.domain.model.Money
import nl.tjedrowald.orderlines.orderline.domain.model.OrderId
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLine
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLinesSnapshot

/** Maps the generated event DTO onto the domain. Generated types never get past this adapter. */
internal fun OrderUpdatedEvent.toSnapshot(): OrderLinesSnapshot =
    OrderLinesSnapshot(
        orderId = OrderId(data.orderId),
        lines = data.lines.map { it.toOrderLine() },
        occurredAt = header.occurredAt.toInstant(),
        changeId = header.eventId,
    )

private fun EventOrderLine.toOrderLine(): OrderLine =
    OrderLine(
        lineNo = lineNo,
        sku = sku,
        quantity = quantity,
        unitPrice = Money.of(unitPrice.value, unitPrice.currency),
    )
