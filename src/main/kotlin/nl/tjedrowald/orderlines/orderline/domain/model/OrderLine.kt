package nl.tjedrowald.orderlines.orderline.domain.model

/** One line of an order, identified within its order by [lineNo]. */
data class OrderLine(
    val lineNo: Int,
    val sku: String,
    val quantity: Int,
    val unitPrice: Money,
) {
    init {
        require(lineNo >= 1) { "Line number must be at least 1, was $lineNo" }
        require(sku.isNotBlank()) { "SKU of line $lineNo must not be blank" }
        require(quantity >= 1) { "Quantity of line $lineNo must be at least 1, was $quantity" }
    }

    val lineTotal: Money
        get() = unitPrice * quantity
}
