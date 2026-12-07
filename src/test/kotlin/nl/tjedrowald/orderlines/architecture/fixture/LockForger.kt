package nl.tjedrowald.orderlines.architecture.fixture

import nl.tjedrowald.orderlines.orderline.domain.model.OrderId
import nl.tjedrowald.orderlines.orderline.port.outbound.OrderLineLock

/** Violates `onlyTheDatabaseAdapterCreatesOrderLineLocks` on purpose. See ArchitectureRulesHaveTeethTest. */
class LockForger {
    fun forge(): OrderLineLock = OrderLineLock(OrderId("ORD-1"))
}
