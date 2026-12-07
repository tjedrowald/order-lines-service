package nl.tjedrowald.orderlines.orderline.port.inbound

import nl.tjedrowald.orderlines.orderline.domain.model.OrderId
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLines

fun interface GetOrderLinesUseCase {
    /** @return the stored lines of [orderId], or null when none are stored. */
    fun get(orderId: OrderId): OrderLines?
}
