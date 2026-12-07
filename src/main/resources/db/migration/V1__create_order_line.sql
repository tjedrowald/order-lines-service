-- The lines of an order, one row per (order_id, line_no). Written only through the native statements in
-- OrderLineJpaRepository, under the order's advisory lock, never through JPA.
CREATE TABLE order_line
(
    order_id          VARCHAR(64) NOT NULL,
    line_no           INTEGER     NOT NULL CHECK (line_no >= 1),
    sku               VARCHAR(64) NOT NULL,
    quantity          INTEGER     NOT NULL CHECK (quantity >= 1),
    unit_price_minor  BIGINT      NOT NULL CHECK (unit_price_minor >= 0),
    currency          VARCHAR(3)  NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    -- A tombstone: a newer snapshot no longer contained this line. Kept so that the order's newest snapshot time
    -- (max(latest_event_time)) survives even a snapshot that removed every line. Reads filter these out.
    removed           BOOLEAN     NOT NULL DEFAULT false,
    -- The event id (or API change id) that last wrote this line, for tracing.
    last_change_id    VARCHAR(64) NOT NULL,
    -- When that change happened at its source. Out-of-order snapshots are detected on this, not on updated_at.
    latest_event_time TIMESTAMPTZ NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL,
    updated_at        TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_order_line PRIMARY KEY (order_id, line_no)
);
