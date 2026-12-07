package nl.tjedrowald.orderlines.orderline

import nl.tjedrowald.orderlines.AbstractIntegrationTest
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.ORDER_ID
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.T1
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.T2
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.T3
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.line
import nl.tjedrowald.orderlines.orderline.OrderLineFixtures.snapshot
import nl.tjedrowald.orderlines.orderline.domain.model.RecordOutcome
import nl.tjedrowald.orderlines.orderline.port.inbound.GetOrderLinesUseCase
import nl.tjedrowald.orderlines.orderline.port.inbound.RecordOrderLinesUseCase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

/** Snapshot semantics and out-of-order handling, end to end through the use case into real PostgreSQL. */
class OrderLineSnapshotIntegrationTest : AbstractIntegrationTest() {
    @Autowired
    private lateinit var recordOrderLines: RecordOrderLinesUseCase

    @Autowired
    private lateinit var getOrderLines: GetOrderLinesUseCase

    @Test
    fun `GIVEN stored lines WHEN a newer snapshot arrives THEN it changes, adds and removes lines`() {
        recordOrderLines.record(snapshot(T1, line(1), line(2)))

        val outcome = recordOrderLines.record(snapshot(T2, line(1, quantity = 5), line(3)))

        assertThat(outcome).isEqualTo(RecordOutcome.Applied(written = 2, removed = 1))
        assertThat(currentLines()).containsExactly(line(1, quantity = 5), line(3))
        assertThat(getOrderLines.get(ORDER_ID)!!.lastChangedAt).isEqualTo(T2)
    }

    @Test
    fun `GIVEN a newer snapshot WHEN an older one arrives late THEN nothing changes, not even lines only the older one has`() {
        recordOrderLines.record(snapshot(T2, line(1, quantity = 5)))

        // Line 2 was removed by T2 (or never existed in it). A per-row guard alone would insert it here.
        val outcome = recordOrderLines.record(snapshot(T1, line(1), line(2)))

        assertThat(outcome).isEqualTo(RecordOutcome.SkippedAsStale(lastAppliedAt = T2))
        assertThat(currentLines()).containsExactly(line(1, quantity = 5))
    }

    @Test
    fun `GIVEN a snapshot was applied WHEN it is redelivered THEN nothing changes`() {
        recordOrderLines.record(snapshot(T1, line(1)))

        assertThat(recordOrderLines.record(snapshot(T1, line(1)))).isEqualTo(RecordOutcome.SkippedAsStale(lastAppliedAt = T1))
        assertThat(currentLines()).containsExactly(line(1))
    }

    @Test
    fun `GIVEN an empty snapshot removed every line WHEN an older snapshot arrives late THEN the order stays empty`() {
        recordOrderLines.record(snapshot(T1, line(1)))
        recordOrderLines.record(snapshot(T3))

        val outcome = recordOrderLines.record(snapshot(T2, line(1), line(2)))

        // The tombstones remember T3, so the late T2 snapshot cannot bring the lines back.
        assertThat(outcome).isEqualTo(RecordOutcome.SkippedAsStale(lastAppliedAt = T3))
        assertThat(getOrderLines.get(ORDER_ID)).isNull()
    }

    @Test
    fun `GIVEN a removed line WHEN a newer snapshot contains it again THEN it is back`() {
        recordOrderLines.record(snapshot(T1, line(1), line(2)))
        recordOrderLines.record(snapshot(T2, line(1)))

        recordOrderLines.record(snapshot(T3, line(1), line(2, quantity = 7)))

        assertThat(currentLines()).containsExactly(line(1), line(2, quantity = 7))
    }

    private fun currentLines() = getOrderLines.get(ORDER_ID)?.lines.orEmpty()
}
