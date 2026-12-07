package nl.tjedrowald.orderlines.orderline.adapter.inbound.rest

import nl.tjedrowald.orderlines.generated.rest.model.OrderLineInput
import nl.tjedrowald.orderlines.orderline.domain.model.Money
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLine
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLines
import java.time.ZoneOffset
import nl.tjedrowald.orderlines.generated.rest.model.Money as MoneyDto
import nl.tjedrowald.orderlines.generated.rest.model.OrderLine as OrderLineDto
import nl.tjedrowald.orderlines.generated.rest.model.OrderLines as OrderLinesDto

internal fun OrderLines.toDto(): OrderLinesDto =
    OrderLinesDto(
        orderId = orderId.value,
        lines = lines.map { it.toDto() },
        totals = totals.map { it.toDto() },
        lastChangedAt = lastChangedAt.atOffset(ZoneOffset.UTC),
    )

private fun OrderLine.toDto(): OrderLineDto =
    OrderLineDto(
        lineNo = lineNo,
        sku = sku,
        quantity = quantity,
        unitPrice = unitPrice.toDto(),
        lineTotal = lineTotal.toDto(),
    )

private fun Money.toDto(): MoneyDto = MoneyDto(value = minorUnits, currency = currency.currencyCode)

internal fun OrderLineInput.toOrderLine(): OrderLine =
    OrderLine(
        lineNo = lineNo,
        sku = sku,
        quantity = quantity,
        unitPrice = Money.of(unitPrice.value, unitPrice.currency),
    )
