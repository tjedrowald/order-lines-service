package nl.tjedrowald.orderlines.orderline.adapter.outbound.database

import nl.tjedrowald.orderlines.orderline.domain.model.Money
import nl.tjedrowald.orderlines.orderline.domain.model.OrderId
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLine
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLines
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLinesSnapshot
import nl.tjedrowald.orderlines.orderline.port.outbound.OrderLineLock
import nl.tjedrowald.orderlines.orderline.port.outbound.OrderLineRepositoryPort
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * The only class that knows about [OrderLineEntity] and [OrderLineJpaRepository]. It maps the domain types
 * crossing [OrderLineRepositoryPort] onto SQL, and it is the only class allowed to create an [OrderLineLock],
 * because it is the one that takes the advisory lock.
 */
@Component
class OrderLineDatabaseAdapter(
    private val repository: OrderLineJpaRepository,
) : OrderLineRepositoryPort {
    // MANDATORY: outside a transaction the advisory lock would be released as soon as the query returned.
    @Transactional(propagation = Propagation.MANDATORY)
    override fun <R> withOrderLinesLock(
        orderId: OrderId,
        block: context(OrderLineLock) () -> R,
    ): R {
        repository.acquireTransactionLock(lockKey(orderId))
        return context(OrderLineLock(orderId)) { block() }
    }

    context(lock: OrderLineLock)
    override fun lastAppliedAt(orderId: OrderId): Instant? {
        lock.requireCovers(orderId)
        return repository.findLastAppliedAt(orderId.value)
    }

    context(lock: OrderLineLock)
    override fun upsertLines(snapshot: OrderLinesSnapshot): Int {
        lock.requireCovers(snapshot.orderId)
        return snapshot.lines.sumOf { line ->
            repository.upsert(
                orderId = snapshot.orderId.value,
                lineNo = line.lineNo,
                sku = line.sku,
                quantity = line.quantity,
                unitPriceMinor = line.unitPrice.minorUnits,
                currency = line.unitPrice.currency.currencyCode,
                changeId = snapshot.changeId,
                occurredAt = snapshot.occurredAt,
            )
        }
    }

    context(lock: OrderLineLock)
    override fun removeLinesNotIn(snapshot: OrderLinesSnapshot): Int {
        lock.requireCovers(snapshot.orderId)
        val orderId = snapshot.orderId.value
        return if (snapshot.lines.isEmpty()) {
            repository.removeAllLines(orderId, snapshot.changeId, snapshot.occurredAt)
        } else {
            repository.removeLinesNotIn(orderId, snapshot.lineNos, snapshot.changeId, snapshot.occurredAt)
        }
    }

    override fun findLines(orderId: OrderId): OrderLines? {
        val rows = repository.findAllByIdOrderIdOrderByIdLineNo(orderId.value)
        val current = rows.filterNot { it.removed }
        if (current.isEmpty()) return null
        return OrderLines(
            orderId = orderId,
            lines = current.map { it.toOrderLine() },
            lastChangedAt = rows.maxOf { it.latestEventTime },
        )
    }

    private fun OrderLineEntity.toOrderLine() =
        OrderLine(
            lineNo = id.lineNo,
            sku = sku,
            quantity = quantity,
            unitPrice = Money.of(unitPriceMinor, currency),
        )

    companion object {
        // Namespaced, so another feature taking advisory locks on its own ids cannot collide with this one by design.
        private const val LOCK_KEY_PREFIX = "order_line:"

        fun lockKey(orderId: OrderId): String = LOCK_KEY_PREFIX + orderId.value
    }
}
