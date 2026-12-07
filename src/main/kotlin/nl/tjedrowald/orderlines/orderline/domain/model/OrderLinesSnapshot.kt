package nl.tjedrowald.orderlines.orderline.domain.model

import java.time.Instant

/**
 * The complete set of lines of [orderId] as it was at [occurredAt]. This is a snapshot, never a delta: a line
 * that is not in [lines] no longer exists, and an empty [lines] means the order has no lines at all.
 *
 * [occurredAt] decides which of two snapshots is newer, whatever order they arrive in. [changeId] identifies
 * the write (the event id, or a generated id for an API call) and is stored for tracing.
 */
data class OrderLinesSnapshot(
    val orderId: OrderId,
    val lines: List<OrderLine>,
    val occurredAt: Instant,
    val changeId: String,
) {
    init {
        val duplicates =
            lines
                .groupingBy { it.lineNo }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        require(duplicates.isEmpty()) { "Snapshot of order $orderId repeats line number(s) $duplicates" }
        require(changeId.isNotBlank()) { "Change id must not be blank" }
    }

    val lineNos: Set<Int>
        get() = lines.mapTo(linkedSetOf()) { it.lineNo }

    /**
     * A snapshot is only applied when it is strictly newer than the last one applied to the order. "Strictly"
     * makes a redelivery of the same snapshot a no-op, so recording is idempotent.
     */
    fun isNewerThan(lastAppliedAt: Instant?): Boolean = lastAppliedAt == null || occurredAt.isAfter(lastAppliedAt)
}
