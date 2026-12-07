package nl.tjedrowald.orderlines.orderline.domain.model

import java.util.Currency

/**
 * An amount in the minor units of [currency] (cents for EUR). Integer minor units, as payment providers use
 * them, so no floating-point rounding can creep in. Formatting for display is left to the client.
 */
data class Money(
    val minorUnits: Long,
    val currency: Currency,
) {
    init {
        require(minorUnits >= 0) { "Amount must not be negative, was $minorUnits" }
    }

    operator fun plus(other: Money): Money {
        require(currency == other.currency) { "Cannot add $currency and ${other.currency}" }
        return Money(Math.addExact(minorUnits, other.minorUnits), currency)
    }

    operator fun times(quantity: Int): Money = Money(Math.multiplyExact(minorUnits, quantity.toLong()), currency)

    companion object {
        /** @throws IllegalArgumentException when [currencyCode] is not an ISO 4217 code. */
        fun of(
            minorUnits: Long,
            currencyCode: String,
        ): Money = Money(minorUnits, Currency.getInstance(currencyCode))
    }
}
