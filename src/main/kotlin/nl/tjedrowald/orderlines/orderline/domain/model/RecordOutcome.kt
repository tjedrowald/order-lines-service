package nl.tjedrowald.orderlines.orderline.domain.model

import java.time.Instant

/** What recording a snapshot did. */
sealed interface RecordOutcome {
    /** The snapshot was newer than everything stored, so it now is the order's state. */
    data class Applied(
        val written: Int,
        val removed: Int,
    ) : RecordOutcome

    /**
     * A snapshot that occurred at or after this one, at [lastAppliedAt], was already applied, so this one changed
     * nothing. This is how an out-of-order or redelivered snapshot ends.
     */
    data class SkippedAsStale(
        val lastAppliedAt: Instant,
    ) : RecordOutcome
}
