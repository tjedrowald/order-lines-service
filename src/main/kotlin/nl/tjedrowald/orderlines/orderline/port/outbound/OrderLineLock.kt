package nl.tjedrowald.orderlines.orderline.port.outbound

import nl.tjedrowald.orderlines.orderline.domain.model.OrderId

/**
 * Proof that the current transaction holds the line lock of [orderId].
 *
 * The only way to get one is [OrderLineRepositoryPort.withOrderLinesLock], and every line write of that port
 * requires one as a context parameter. Writing an order's lines without taking the lock first therefore does
 * not compile. The constructor is `internal`, the narrowest visibility Kotlin offers across files, so
 * `ArchitectureRulesTest` closes the remaining gap: only the database adapter may call it.
 *
 * The token is only valid inside the block it was handed to. Do not store it, or capture it in work that runs
 * later (another thread, a coroutine, an after-commit callback), because the lock is released when the
 * transaction ends.
 */
class OrderLineLock internal constructor(
    val orderId: OrderId,
) {
    /** Guards against writing order B while holding the lock of order A. */
    fun requireCovers(orderId: OrderId) {
        check(orderId == this.orderId) { "Line lock of order ${this.orderId} used to write order $orderId" }
    }
}
