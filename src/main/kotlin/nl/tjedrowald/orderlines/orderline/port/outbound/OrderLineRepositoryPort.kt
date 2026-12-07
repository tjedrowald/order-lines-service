package nl.tjedrowald.orderlines.orderline.port.outbound

import nl.tjedrowald.orderlines.orderline.domain.model.OrderId
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLines
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLinesSnapshot
import java.time.Instant

/**
 * Persistence of order lines, in the terms the application layer needs. The database adapter behind it owns
 * the JPA entity and the SQL. Only framework-free domain types cross this port.
 *
 * Everything that decides or changes an order's lines requires an [OrderLineLock] context parameter. That
 * includes [lastAppliedAt], which is only a read, because a read that a write depends on is only valid while
 * no other writer can get in between.
 */
interface OrderLineRepositoryPort {
    /**
     * Waits until no other transaction holds the line lock of [orderId], then holds it until the caller's
     * transaction commits or rolls back, and runs [block] with the [OrderLineLock] the functions below require.
     * Writers of one order are serialized this way: they cannot deadlock on the line rows, interleave their
     * writes, or act on a check that another writer has made stale. Other orders are not affected.
     *
     * Must be called inside a transaction.
     */
    fun <R> withOrderLinesLock(
        orderId: OrderId,
        block: context(OrderLineLock) () -> R,
    ): R

    /** When the newest snapshot applied to [orderId] occurred, or null if none was. Removed lines count too. */
    context(lock: OrderLineLock)
    fun lastAppliedAt(orderId: OrderId): Instant?

    /**
     * Inserts each line of [snapshot], or overwrites the stored line in place (bringing back a removed one).
     *
     * @return the number of lines written.
     */
    context(lock: OrderLineLock)
    fun upsertLines(snapshot: OrderLinesSnapshot): Int

    /**
     * Removes the current lines of the order that [snapshot] no longer contains, which is all of them when the
     * snapshot is empty. A removed line is kept as a tombstone carrying the snapshot's time, so [lastAppliedAt]
     * still knows about the snapshot after an order's last line is gone.
     *
     * @return the number of lines removed.
     */
    context(lock: OrderLineLock)
    fun removeLinesNotIn(snapshot: OrderLinesSnapshot): Int

    /** @return the current (not removed) lines of [orderId], or null when there are none. */
    fun findLines(orderId: OrderId): OrderLines?
}
