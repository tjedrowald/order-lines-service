package nl.tjedrowald.orderlines.orderline.application.service

import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.ORDER_ID
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.T1
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.T2
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.line
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.snapshot
import nl.tjedrowald.orderlines.orderline.domain.model.OrderId
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLines
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLinesSnapshot
import nl.tjedrowald.orderlines.orderline.domain.model.RecordOutcome
import nl.tjedrowald.orderlines.orderline.port.outbound.OrderLineLock
import nl.tjedrowald.orderlines.orderline.port.outbound.OrderLineRepositoryPort
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * The service is small: lock, check, upsert, reconcile removals. Its collaborator is a hand-written fake rather
 * than a mock, which the port makes trivial. The SQL behind the port is tested against a real PostgreSQL in the
 * integration tests, not against a fake that would re-implement it.
 */
class OrderLineServiceTest {
    private val port = RecordingOrderLinePort()
    private val service = OrderLineService(port)

    @Test
    fun `GIVEN a new order WHEN a snapshot is recorded THEN check and writes all run inside the lock of that order`() {
        val outcome = service.record(snapshot(T1, line(1), line(2)))

        assertThat(outcome).isEqualTo(RecordOutcome.Applied(written = 2, removed = 0))
        assertThat(port.calls).containsExactly(
            "lock ORD-1",
            "lastAppliedAt ORD-1 under lock ORD-1",
            "upsert ORD-1 under lock ORD-1",
            "removeNotIn ORD-1 under lock ORD-1",
            "unlock ORD-1",
        )
    }

    @Test
    fun `GIVEN an older snapshot was applied WHEN a newer one is recorded THEN it is applied`() {
        port.lastAppliedAt = T1
        port.removeResult = 1

        val outcome = service.record(snapshot(T2, line(1)))

        assertThat(outcome).isEqualTo(RecordOutcome.Applied(written = 1, removed = 1))
    }

    @Test
    fun `GIVEN a newer snapshot was applied WHEN an older one arrives late THEN nothing is written`() {
        port.lastAppliedAt = T2

        val outcome = service.record(snapshot(T1, line(1), line(2)))

        assertThat(outcome).isEqualTo(RecordOutcome.SkippedAsStale(lastAppliedAt = T2))
        assertThat(port.calls).containsExactly("lock ORD-1", "lastAppliedAt ORD-1 under lock ORD-1", "unlock ORD-1")
    }

    @Test
    fun `GIVEN a snapshot was applied WHEN it is redelivered THEN nothing is written, so recording is idempotent`() {
        port.lastAppliedAt = T1

        assertThat(service.record(snapshot(T1, line(1)))).isEqualTo(RecordOutcome.SkippedAsStale(lastAppliedAt = T1))
    }

    @Test
    fun `GIVEN an empty snapshot WHEN recorded THEN removals are still reconciled`() {
        port.lastAppliedAt = T1
        port.removeResult = 2

        val outcome = service.record(snapshot(T2))

        assertThat(outcome).isEqualTo(RecordOutcome.Applied(written = 0, removed = 2))
    }

    @Test
    fun `GIVEN stored lines WHEN read THEN they are returned as stored`() {
        val stored = OrderLines(ORDER_ID, listOf(line(1)), T1)
        port.stored = stored

        assertThat(service.get(ORDER_ID)).isEqualTo(stored)
    }

    /** Records what the service asked for, and under which lock. */
    private class RecordingOrderLinePort : OrderLineRepositoryPort {
        val calls = mutableListOf<String>()
        var lastAppliedAt: Instant? = null
        var removeResult = 0
        var stored: OrderLines? = null

        override fun <R> withOrderLinesLock(
            orderId: OrderId,
            block: context(OrderLineLock) () -> R,
        ): R {
            calls += "lock $orderId"
            return context(OrderLineLock(orderId)) { block() }.also { calls += "unlock $orderId" }
        }

        context(lock: OrderLineLock)
        override fun lastAppliedAt(orderId: OrderId): Instant? {
            calls += "lastAppliedAt $orderId under lock ${lock.orderId}"
            return lastAppliedAt
        }

        context(lock: OrderLineLock)
        override fun upsertLines(snapshot: OrderLinesSnapshot): Int {
            calls += "upsert ${snapshot.orderId} under lock ${lock.orderId}"
            return snapshot.lines.size
        }

        context(lock: OrderLineLock)
        override fun removeLinesNotIn(snapshot: OrderLinesSnapshot): Int {
            calls += "removeNotIn ${snapshot.orderId} under lock ${lock.orderId}"
            return removeResult
        }

        override fun findLines(orderId: OrderId): OrderLines? = stored
    }
}
