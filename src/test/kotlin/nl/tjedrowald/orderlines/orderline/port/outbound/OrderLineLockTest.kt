package nl.tjedrowald.orderlines.orderline.port.outbound

import nl.tjedrowald.orderlines.orderline.domain.model.OrderId
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class OrderLineLockTest {
    private val lock = OrderLineLock(OrderId("ORD-1"))

    @Test
    fun `GIVEN the lock of an order WHEN it is used for that order THEN it is accepted`() {
        assertThatCode { lock.requireCovers(OrderId("ORD-1")) }.doesNotThrowAnyException()
    }

    @Test
    fun `GIVEN the lock of an order WHEN it is used to write another order THEN it is rejected`() {
        assertThatThrownBy { lock.requireCovers(OrderId("ORD-2")) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessage("Line lock of order ORD-1 used to write order ORD-2")
    }
}
