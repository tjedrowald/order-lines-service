package nl.tjedrowald.orderlines.orderline.port.inbound

import nl.tjedrowald.orderlines.orderline.domain.model.OrderLinesSnapshot
import nl.tjedrowald.orderlines.orderline.domain.model.RecordOutcome

/**
 * Stores a snapshot of an order's lines, unless a newer one is already stored. Driven by both the Kafka consumer
 * and the REST API. Because the port speaks domain types only, neither of them depends on the other's
 * transport.
 */
fun interface RecordOrderLinesUseCase {
    fun record(snapshot: OrderLinesSnapshot): RecordOutcome
}
