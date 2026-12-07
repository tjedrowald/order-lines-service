package nl.tjedrowald.orderlines.orderline.domain.model

import java.time.Instant

/** The current lines of an order, as read back. [lastChangedAt] is when the last applied snapshot occurred. */
data class OrderLines(
    val orderId: OrderId,
    val lines: List<OrderLine>,
    val lastChangedAt: Instant,
) {
    init {
        require(lines.isNotEmpty()) { "An order without lines cannot be read back" }
    }

    /** The sum of the line totals per currency, usually a single entry. */
    val totals: List<Money>
        get() =
            lines
                .groupBy { it.unitPrice.currency }
                .values
                .map { linesInCurrency -> linesInCurrency.map { it.lineTotal }.reduce(Money::plus) }
}
