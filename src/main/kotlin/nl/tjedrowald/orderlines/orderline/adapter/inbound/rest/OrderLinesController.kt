package nl.tjedrowald.orderlines.orderline.adapter.inbound.rest

import nl.tjedrowald.orderlines.generated.rest.api.OrderLinesApi
import nl.tjedrowald.orderlines.generated.rest.model.ReplaceOrderLinesRequest
import nl.tjedrowald.orderlines.orderline.domain.model.OrderId
import nl.tjedrowald.orderlines.orderline.domain.model.OrderLinesSnapshot
import nl.tjedrowald.orderlines.orderline.domain.model.RecordOutcome
import nl.tjedrowald.orderlines.orderline.port.inbound.GetOrderLinesUseCase
import nl.tjedrowald.orderlines.orderline.port.inbound.RecordOrderLinesUseCase
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.ErrorResponseException
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.util.UUID
import nl.tjedrowald.orderlines.generated.rest.model.OrderLines as OrderLinesDto

/**
 * Driving adapter for api/openapi.yaml. The routes, parameter validation and DTOs are generated from the
 * contract into [OrderLinesApi]. This class only maps between those DTOs and the domain.
 */
@RestController
class OrderLinesController(
    private val getOrderLines: GetOrderLinesUseCase,
    private val recordOrderLines: RecordOrderLinesUseCase,
    private val clock: Clock,
) : OrderLinesApi {
    override fun getOrderLines(orderId: String): ResponseEntity<OrderLinesDto> {
        val orderLines =
            getOrderLines.get(OrderId(orderId))
                ?: throw problem(HttpStatus.NOT_FOUND, "No lines are stored for order $orderId")
        return ResponseEntity.ok(orderLines.toDto())
    }

    // The API call is a snapshot too, timed by when the server received it. See the operation description in the spec.
    override fun replaceOrderLines(
        orderId: String,
        replaceOrderLinesRequest: ReplaceOrderLinesRequest,
    ): ResponseEntity<Unit> {
        val snapshot =
            OrderLinesSnapshot(
                orderId = OrderId(orderId),
                lines = replaceOrderLinesRequest.lines.map { it.toOrderLine() },
                occurredAt = clock.instant(),
                changeId = "api-${UUID.randomUUID()}",
            )
        return when (val outcome = recordOrderLines.record(snapshot)) {
            is RecordOutcome.Applied -> ResponseEntity.noContent().build()

            is RecordOutcome.SkippedAsStale -> throw problem(
                HttpStatus.CONFLICT,
                "A change of order $orderId that occurred at ${outcome.lastAppliedAt} is already stored, " +
                    "which is not older than this request (${snapshot.occurredAt})",
            )
        }
    }

    private fun problem(
        status: HttpStatus,
        detail: String,
    ) = ErrorResponseException(status, ProblemDetail.forStatusAndDetail(status, detail), null)
}
