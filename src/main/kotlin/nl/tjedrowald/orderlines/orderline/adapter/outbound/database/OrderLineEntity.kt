package nl.tjedrowald.orderlines.orderline.adapter.outbound.database

import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.hibernate.annotations.Immutable
import java.io.Serializable
import java.time.Instant

/**
 * Read side of the `order_line` table. It is never saved through JPA: every write goes through the native
 * statements in [OrderLineJpaRepository], so the entity is marked [Immutable].
 */
@Entity
@Immutable
@Table(name = "order_line")
class OrderLineEntity(
    @EmbeddedId
    val id: OrderLineKey,
    val sku: String,
    val quantity: Int,
    val unitPriceMinor: Long,
    val currency: String,
    /** A tombstone: the line was removed by the snapshot at [latestEventTime]. */
    val removed: Boolean,
    val lastChangeId: String,
    val latestEventTime: Instant,
    val createdAt: Instant,
    val updatedAt: Instant,
)

@Embeddable
data class OrderLineKey(
    @Column(name = "order_id")
    val orderId: String,
    @Column(name = "line_no")
    val lineNo: Int,
) : Serializable
