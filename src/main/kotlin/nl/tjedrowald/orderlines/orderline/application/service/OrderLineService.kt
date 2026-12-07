package nl.tjedrowald.orderlines.orderline.application.service

import nl.tjedrowald.orderlines.orderline.domain.model.OrderId
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLines
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLinesSnapshot
import nl.tjedrowald.orderlines.orderline.domain.model.RecordOutcome
import nl.tjedrowald.orderlines.orderline.port.inbound.GetOrderLinesUseCase
import nl.tjedrowald.orderlines.orderline.port.inbound.RecordOrderLinesUseCase
import nl.tjedrowald.orderlines.orderline.port.outbound.OrderLineRepositoryPort
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Applies a snapshot of an order's lines all-or-nothing, in one transaction, under the order's lock:
 *
 * 1. check that the snapshot is newer than the last one applied, and skip it otherwise;
 * 2. upsert what it contains;
 * 3. remove what it no longer contains.
 *
 * Step 1 is a check-then-act, and it is only correct because no other writer of this order can run between the
 * check and the writes. That is what the lock guarantees. Every call in the block requires the lock as a context
 * parameter, so a version of this method that forgets it does not compile.
 */
@Service
class OrderLineService(
    private val orderLines: OrderLineRepositoryPort,
) : RecordOrderLinesUseCase,
    GetOrderLinesUseCase {
    @Transactional
    override fun record(snapshot: OrderLinesSnapshot): RecordOutcome =
        orderLines.withOrderLinesLock(snapshot.orderId) {
            val lastAppliedAt = orderLines.lastAppliedAt(snapshot.orderId)
            if (!snapshot.isNewerThan(lastAppliedAt)) {
                return@withOrderLinesLock RecordOutcome.SkippedAsStale(lastAppliedAt = checkNotNull(lastAppliedAt))
            }

            RecordOutcome.Applied(
                written = orderLines.upsertLines(snapshot),
                removed = orderLines.removeLinesNotIn(snapshot),
            )
        }

    @Transactional(readOnly = true)
    override fun get(orderId: OrderId): OrderLines? = orderLines.findLines(orderId)
}
