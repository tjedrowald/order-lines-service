# order-lines-service

A small Kotlin / Spring Boot service that keeps the **current lines of an order** up to date from two sources:
a Kafka event and a REST API. It is deliberately small (one feature, one table), so the interesting parts are
easy to find:

1. **Concurrency and ordering done right.** Writes for one order are serialized with a PostgreSQL advisory lock.
   A snapshot is applied all-or-nothing, and only when it is newer than what is stored. Late, duplicated and
   concurrent events all end in the correct state.
2. **The lock is enforced by the compiler.** Every write to the port requires an `OrderLineLock` as a Kotlin
   **context parameter**, and the only way to get one is to take the lock. Forgetting it is a compile error,
   not a production incident.
3. **Hexagonal architecture, enforced by tests.** ArchUnit rules fail the build when a dependency points the
   wrong way. A second test proves the rules fail on a deliberate violation, so none of them passes vacuously.
4. **Contract-first APIs.** `api/openapi.yaml` (REST) and `api/asyncapi.yaml` (Kafka) are the source of truth.
   The controller interface and all DTOs are generated from them, and a contract test checks the running service
   against the OpenAPI spec.

It is a distilled version of patterns I built for a production event-processing service. The domain here is a
generic order and everything here is written from scratch.

## The problem

Producers publish an `order-updated` event whenever an order's lines change. Each event is a **snapshot**: the
complete current set of lines, never a delta. A line missing from a newer snapshot has been removed.

That sounds simple until events arrive late, twice or at the same time:

| What happens                                            | What must happen                                  |
|---------------------------------------------------------|---------------------------------------------------|
| An older snapshot arrives after a newer one             | Ignore it, including lines only it has            |
| The same snapshot is delivered twice                    | The second delivery changes nothing               |
| Two writers (Kafka, the REST API) hit one order at once | No deadlock, no interleaving of their writes      |
| A snapshot removes every line, then an older one arrives | The order stays empty                            |
| An event is malformed or breaks the contract            | Dead-letter it straight away, do not block the partition |

## How it works

```
 Kafka: orders.order-updated.v1             REST: PUT/GET /orders/{orderId}/lines
            │                                              │
 ┌──────────▼──────────────┐              ┌────────────────▼──────────────┐
 │ OrderUpdatedConsumer    │              │ OrderLinesController          │  driving adapters
 │ (generated event DTOs)  │              │ (implements generated API)    │  map DTO ⇄ domain
 └──────────┬──────────────┘              └────────────────┬──────────────┘
            └───────────────┐            ┌─────────────────┘
                   ┌────────▼────────────▼────────┐
                   │ RecordOrderLinesUseCase /    │  inbound ports (domain types only)
                   │ GetOrderLinesUseCase         │
                   └──────────────┬───────────────┘
                   ┌──────────────▼───────────────┐
                   │ OrderLineService             │  application: lock → check → upsert → remove
                   └──────────────┬───────────────┘
                   ┌──────────────▼───────────────┐
                   │ OrderLineRepositoryPort      │  outbound port, writes need context(OrderLineLock)
                   └──────────────┬───────────────┘
                   ┌──────────────▼───────────────┐
                   │ OrderLineDatabaseAdapter     │  pg_advisory_xact_lock + native SQL
                   └──────────────────────────────┘
```

The core of it, from `OrderLineService`:

```kotlin
@Transactional
override fun record(snapshot: OrderLinesSnapshot): RecordOutcome =
    orderLines.withOrderLinesLock(snapshot.orderId) {           // waits for other writers of this order
        val lastAppliedAt = orderLines.lastAppliedAt(snapshot.orderId)
        if (!snapshot.isNewerThan(lastAppliedAt)) {
            return@withOrderLinesLock RecordOutcome.SkippedAsStale(lastAppliedAt = checkNotNull(lastAppliedAt))
        }
        RecordOutcome.Applied(
            written = orderLines.upsertLines(snapshot),          // context(lock: OrderLineLock)
            removed = orderLines.removeLinesNotIn(snapshot),     // context(lock: OrderLineLock)
        )
    }
```

Remove the `withOrderLinesLock` wrapper and the build fails:

```
e: OrderLineService.kt:30:38 No context argument for 'lock: OrderLineLock' found.
```

### Design decisions

- **Advisory lock rather than `SELECT … FOR UPDATE`.** There is no parent row to lock. The first snapshot of an
  order arrives when no row exists yet, and two concurrent inserts would race. `pg_advisory_xact_lock` locks a
  key, not a row, and is released on commit or rollback, so it cannot leak.
- **Why a lock with Kafka at all?** Keying on `orderId` keeps one order's events on one partition, but that is
  not the only way in. The REST API writes the same rows, and rebalances, replays and dead-letter re-drives can
  put two writers on one order. The lock also makes the check-then-act (step 1 above) race-free, which a
  per-row guard alone cannot do.
- **All-or-nothing snapshots and tombstones.** A per-row `WHERE stored_time < incoming_time` guard only
  protects rows that exist: a late snapshot could re-insert a line that a newer snapshot had removed. The
  service compares against the order's newest applied snapshot instead, under the lock. Removed lines stay as
  tombstones, so that time survives even a snapshot that removed every line. The per-row guard stays in the SQL
  as a second line of defence.
- **`lastAppliedAt` requires the lock too.** It is only a read, but a read that a write depends on is only
  valid while no other writer can get in between.
- **The lock token cannot be forged.** `OrderLineLock` has an `internal` constructor, and an ArchUnit rule
  allows only the database adapter to call it.
- **Error classification.** In the Kafka listener, invalid JSON, a schema violation or a broken business rule
  goes straight to `orders.order-updated.v1.DLT`, with the cause in the headers. Everything else is retried in
  place with exponential backoff, which keeps the partition in order. On the REST side the same failures are
  a `400 application/problem+json`, and a write older than the stored state is a `409`.
- **Money in integer minor units plus an ISO 4217 code**, as payment providers use it. No floating point.
- **Contracts remove ambiguity.** `lines` is *required* in the event, so "no lines" (`[]`) can never be
  confused with "did not send lines". The Kafka key must equal `data.orderId`, and an event that breaks that
  is rejected.

## Running it

Requirements: JDK 25, and Docker or Podman.

```bash
./gradlew build                 # unit tests, ArchUnit, ktlint, integration tests (Testcontainers)
./gradlew test                  # fast tests only, no Docker needed

docker compose up -d            # PostgreSQL + Kafka (or: podman compose up -d)
./gradlew bootRun               # the service on :8080
scripts/demo.sh                 # guided run: ordering, staleness, dead letters, REST
scripts/lock-demo.sh            # a second writer waits on the per-order lock, other orders do not
scripts/reset.sh                # clear stored lines and dead letters, to run the demo again
```

Useful endpoints while it runs:

| URL                                             | What                                     |
|-------------------------------------------------|------------------------------------------|
| `GET  /orders/{orderId}/lines`                  | Current lines and totals                 |
| `PUT  /orders/{orderId}/lines`                  | Replace all lines                        |
| `GET  /contracts/openapi.yaml`, `asyncapi.yaml` | The contracts the service was built from |
| `GET  /actuator/health`, `/actuator/prometheus` | Health probes and metrics                |

Publish a single event: `scripts/publish-event.sh scripts/events/01-order-placed.json`.

## Tests

| Suite                                   | What it proves                                                                   |
|-----------------------------------------|----------------------------------------------------------------------------------|
| `ArchitectureRulesTest`                 | Hexagonal layering, framework-free core, contract DTOs stay in their adapter, only the adapter creates locks |
| `ArchitectureRulesHaveTeethTest`        | Those rules fail on deliberately violating fixtures                             |
| `OrderLineServiceTest`                  | Check and writes run inside the lock, upsert before remove, stale means no writes (hand-written fake, no mocks) |
| `OrderLinesControllerTest`              | REST mapping, problem details (400, 404, 409), server-timed snapshot            |
| `OrderUpdatedEventMappingTest`          | Contract validation of events, and missing versus empty `lines`                 |
| `OrderLineSnapshotIntegrationTest`      | Snapshot semantics against real PostgreSQL: late, duplicate and empty snapshots |
| `OrderLineLockIntegrationTest`          | A second writer really waits on the advisory lock (checked in `pg_locks`), other orders do not |
| `OrderUpdatedKafkaIntegrationTest`      | Real Kafka end to end: stored, skipped as stale, dead-lettered                  |
| `OrderLinesApiContractTest`             | Responses of the running service validate against `api/openapi.yaml`           |

## Project layout

```
api/                       openapi.yaml, asyncapi.yaml (source of truth, code is generated from these)
src/main/kotlin/…/orderlines/
  orderline/               the feature, package-by-feature + hexagonal
    domain/model/          plain Kotlin: OrderId, OrderLine, Money, OrderLinesSnapshot, RecordOutcome
    port/inbound/          use cases the adapters call
    port/outbound/         what the core needs: OrderLineRepositoryPort, OrderLineLock
    application/service/   OrderLineService
    adapter/inbound/       kafka/ (consumer, event mapper), rest/ (controller, API mapper)
    adapter/outbound/      database/ (JPA entity, native SQL, advisory lock)
  shared/                  cross-cutting: Kafka error handling, problem details, clock, locale
src/main/resources/db/migration/   Flyway
src/test/                  unit and architecture tests
src/integrationTest/       Testcontainers: PostgreSQL 18, Kafka 4.1 (KRaft)
scripts/                   demo and sample events
```

Stack: Kotlin 2.4, Spring Boot 4, Java 25, PostgreSQL, Kafka, Flyway, OpenAPI Generator, ArchUnit, Testcontainers.

## What I would add next

- **Retention for tombstones.** They are bounded by the distinct line numbers per order, but closed orders should
  eventually be cleaned up.
- **An outbox** to publish an `order-lines-changed` event in the same transaction as the write.
- **Optimistic concurrency on the API** (`ETag` / `If-Match`), so a client can tell "my write lost" apart from
  "nobody else wrote".
- **Security** (OAuth2 resource server) and **CI** (GitHub Actions running `./gradlew build`).
