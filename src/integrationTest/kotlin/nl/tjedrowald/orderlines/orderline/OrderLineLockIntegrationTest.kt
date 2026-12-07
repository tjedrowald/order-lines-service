package nl.tjedrowald.orderlines.orderline

import nl.tjedrowald.orderlines.AbstractIntegrationTest
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.ORDER_ID
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.T1
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.T2
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.line
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.snapshot
import nl.tjedrowald.orderlines.orderline.adapter.outbound.database.OrderLineDatabaseAdapter
import nl.tjedrowald.orderlines.orderline.application.service.OrderLineService
import nl.tjedrowald.orderlines.orderline.domain.model.OrderId
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLinesSnapshot
import nl.tjedrowald.orderlines.orderline.domain.model.RecordOutcome
import nl.tjedrowald.orderlines.orderline.port.inbound.GetOrderLinesUseCase
import nl.tjedrowald.orderlines.orderline.port.outbound.OrderLineLock
import nl.tjedrowald.orderlines.orderline.port.outbound.OrderLineRepositoryPort
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.kotlin.atMost
import org.awaitility.kotlin.await
import org.awaitility.kotlin.untilAsserted
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The advisory lock against a real PostgreSQL. A first writer is parked inside its transaction, holding the lock,
 * and `pg_locks` shows whether a second writer is waiting for it.
 *
 * The service is constructed by hand around a port that can park, and every call runs in a [TransactionTemplate],
 * the same transaction the `@Transactional` service method would open.
 */
class OrderLineLockIntegrationTest : AbstractIntegrationTest() {
    @Autowired
    private lateinit var databaseAdapter: OrderLineRepositoryPort

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var getOrderLines: GetOrderLinesUseCase

    private val executor = Executors.newFixedThreadPool(2)

    @AfterEach
    fun shutdown() {
        executor.shutdownNow()
    }

    @Test
    fun `GIVEN a writer holding the lock of an order WHEN a newer snapshot arrives THEN it waits, then applies on top`() {
        val parking = ParkingPort(databaseAdapter)
        val service = OrderLineService(parking)

        val older = executor.submit<RecordOutcome> { inTransaction { service.record(snapshot(T1, line(1), line(2))) } }
        assertThat(parking.parked.await(10, TimeUnit.SECONDS)).isTrue()

        val newer = executor.submit<RecordOutcome> { inTransaction { service.record(snapshot(T2, line(1, quantity = 3))) } }
        await atMost Duration.ofSeconds(10) untilAsserted { assertThat(waitingLockRequests(ORDER_ID)).isEqualTo(1) }
        assertThat(newer.isDone).isFalse()

        parking.release.countDown()

        assertThat(older.get(10, TimeUnit.SECONDS)).isEqualTo(RecordOutcome.Applied(written = 2, removed = 0))
        assertThat(newer.get(10, TimeUnit.SECONDS)).isEqualTo(RecordOutcome.Applied(written = 1, removed = 1))
        assertThat(getOrderLines.get(ORDER_ID)!!.lines).containsExactly(line(1, quantity = 3))
    }

    @Test
    fun `GIVEN a writer holding the lock of an order WHEN an older snapshot arrives THEN it waits, then sees it is stale`() {
        val parking = ParkingPort(databaseAdapter)
        val service = OrderLineService(parking)

        val newer = executor.submit<RecordOutcome> { inTransaction { service.record(snapshot(T2, line(1, quantity = 3))) } }
        assertThat(parking.parked.await(10, TimeUnit.SECONDS)).isTrue()

        // Without the lock this check would run now, see no committed lines, and apply the older snapshot.
        val older = executor.submit<RecordOutcome> { inTransaction { service.record(snapshot(T1, line(1), line(2))) } }
        await atMost Duration.ofSeconds(10) untilAsserted { assertThat(waitingLockRequests(ORDER_ID)).isEqualTo(1) }

        parking.release.countDown()

        assertThat(newer.get(10, TimeUnit.SECONDS)).isInstanceOf(RecordOutcome.Applied::class.java)
        assertThat(older.get(10, TimeUnit.SECONDS)).isEqualTo(RecordOutcome.SkippedAsStale(lastAppliedAt = T2))
        assertThat(getOrderLines.get(ORDER_ID)!!.lines).containsExactly(line(1, quantity = 3))
    }

    @Test
    fun `GIVEN a writer holding the lock of one order WHEN another order is written THEN it does not wait`() {
        val parking = ParkingPort(databaseAdapter)
        val service = OrderLineService(parking)
        val otherOrder = OrderId("ORD-2")

        executor.submit<RecordOutcome> { inTransaction { service.record(snapshot(T1, line(1))) } }
        assertThat(parking.parked.await(10, TimeUnit.SECONDS)).isTrue()

        val other = executor.submit<RecordOutcome> { inTransaction { service.record(snapshot(T1, line(1), orderId = otherOrder)) } }

        assertThat(other.get(10, TimeUnit.SECONDS)).isEqualTo(RecordOutcome.Applied(written = 1, removed = 0))
        parking.release.countDown()
    }

    @Test
    fun `GIVEN no transaction WHEN the lock is taken THEN it fails, because the lock would be released at once`() {
        assertThatThrownBy { databaseAdapter.withOrderLinesLock(ORDER_ID) { } }
            .isInstanceOf(IllegalTransactionStateException::class.java)
    }

    private fun <T : Any> inTransaction(block: () -> T): T = transactionTemplate.execute { block() }

    /** Lock requests on the order's advisory lock that are waiting, not granted. */
    private fun waitingLockRequests(orderId: OrderId): Int = jdbcTemplate.queryForObject(
        """
            SELECT count(*) FROM pg_locks
            WHERE locktype = 'advisory' AND NOT granted AND objsubid = 1
              AND ((classid::bigint << 32) | objid::bigint) = hashtextextended(?, 0)
            """,
        Int::class.java,
        OrderLineDatabaseAdapter.lockKey(orderId),
    )!!

    /** Delegates to the real adapter, but parks the first writer after its upsert, while it holds the lock. */
    private class ParkingPort(
        private val delegate: OrderLineRepositoryPort,
    ) : OrderLineRepositoryPort by delegate {
        val parked = CountDownLatch(1)
        val release = CountDownLatch(1)
        private val upserts = AtomicInteger()

        context(lock: OrderLineLock)
        override fun upsertLines(snapshot: OrderLinesSnapshot): Int {
            val written = delegate.upsertLines(snapshot)
            if (upserts.incrementAndGet() == 1) {
                parked.countDown()
                release.await(30, TimeUnit.SECONDS)
            }
            return written
        }
    }
}
