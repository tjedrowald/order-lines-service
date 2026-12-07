package nl.tjedrowald.orderlines.orderline.domain.model

/** Business identifier of an order, as the producers and the API know it. */
@JvmInline
value class OrderId(
    val value: String,
) {
    init {
        require(FORMAT.matches(value)) { "Order id '$value' does not match ${FORMAT.pattern}" }
    }

    override fun toString(): String = value

    private companion object {
        val FORMAT = Regex("^[A-Z0-9-]{1,64}$")
    }
}
