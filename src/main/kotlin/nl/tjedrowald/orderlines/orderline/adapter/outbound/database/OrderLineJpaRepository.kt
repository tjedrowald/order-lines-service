package nl.tjedrowald.orderlines.orderline.adapter.outbound.database

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.NativeQuery
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface OrderLineJpaRepository : JpaRepository<OrderLineEntity, OrderLineKey> {
    /**
     * Takes a transaction-scoped Postgres advisory lock on the 64-bit hash of [lockKey], waiting while another
     * transaction holds it. It is released on commit or rollback, so it cannot leak. It works for an order that
     * has no rows yet, which `SELECT ... FOR UPDATE` cannot do. A hash collision only makes two unrelated orders
     * wait for each other. `pg_advisory_xact_lock` returns `void`, so it is selected from rather than projected.
     */
    @NativeQuery("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:lockKey, 0))")
    fun acquireTransactionLock(
        @Param("lockKey") lockKey: String,
    ): Int

    /** Tombstones included, so the time of a snapshot that removed every line is not forgotten. */
    @Query("SELECT max(e.latestEventTime) FROM OrderLineEntity e WHERE e.id.orderId = :orderId")
    fun findLastAppliedAt(
        @Param("orderId") orderId: String,
    ): Instant?

    /**
     * Inserts a line, or overwrites the stored one in place and clears its tombstone.
     *
     * The `WHERE` on the conflict branch is a second line of defence: the service has already skipped a stale
     * snapshot under the lock, but the statement on its own still never rolls a line back to an older state.
     */
    @Modifying
    @NativeQuery(
        """
        INSERT INTO order_line (
            order_id, line_no, sku, quantity, unit_price_minor, currency,
            removed, last_change_id, latest_event_time, created_at, updated_at
        ) VALUES (
            :orderId, :lineNo, :sku, :quantity, :unitPriceMinor, :currency,
            false, :changeId, :occurredAt, now(), now()
        )
        ON CONFLICT (order_id, line_no) DO UPDATE SET
            sku = EXCLUDED.sku,
            quantity = EXCLUDED.quantity,
            unit_price_minor = EXCLUDED.unit_price_minor,
            currency = EXCLUDED.currency,
            removed = false,
            last_change_id = EXCLUDED.last_change_id,
            latest_event_time = EXCLUDED.latest_event_time,
            updated_at = now()
        WHERE order_line.latest_event_time < EXCLUDED.latest_event_time
        """,
    )
    @Suppress("LongParameterList")
    fun upsert(
        @Param("orderId") orderId: String,
        @Param("lineNo") lineNo: Int,
        @Param("sku") sku: String,
        @Param("quantity") quantity: Int,
        @Param("unitPriceMinor") unitPriceMinor: Long,
        @Param("currency") currency: String,
        @Param("changeId") changeId: String,
        @Param("occurredAt") occurredAt: Instant,
    ): Int

    /** Tombstones the current lines of an order that are not in [keptLineNos] and older than [occurredAt]. */
    @Modifying
    @NativeQuery(
        """
        UPDATE order_line
        SET removed = true, last_change_id = :changeId, latest_event_time = :occurredAt, updated_at = now()
        WHERE order_id = :orderId
          AND NOT removed
          AND latest_event_time < :occurredAt
          AND line_no NOT IN (:keptLineNos)
        """,
    )
    fun removeLinesNotIn(
        @Param("orderId") orderId: String,
        @Param("keptLineNos") keptLineNos: Collection<Int>,
        @Param("changeId") changeId: String,
        @Param("occurredAt") occurredAt: Instant,
    ): Int

    /**
     * Tombstones every current line of an order that is older than [occurredAt]. This is the empty-snapshot case
     * of [removeLinesNotIn], as a separate statement because `NOT IN ()` is not valid SQL.
     */
    @Modifying
    @NativeQuery(
        """
        UPDATE order_line
        SET removed = true, last_change_id = :changeId, latest_event_time = :occurredAt, updated_at = now()
        WHERE order_id = :orderId
          AND NOT removed
          AND latest_event_time < :occurredAt
        """,
    )
    fun removeAllLines(
        @Param("orderId") orderId: String,
        @Param("changeId") changeId: String,
        @Param("occurredAt") occurredAt: Instant,
    ): Int

    fun findAllByIdOrderIdOrderByIdLineNo(orderId: String): List<OrderLineEntity>
}
