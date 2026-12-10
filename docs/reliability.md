# Reliability (LedgerFlow)

Decisions: ADR-0014. Runbooks: `docs/runbooks.md`. Failure matrix:
`docs/failure-modes.md`. Chaos tests: `docs/chaos-tests.md`.

## Delivery guarantees

- **At-least-once everywhere, exactly-once by idempotent consumers.**
  Kafka producer idempotence is on, `acks=all`; consumers
  deduplicate on `eventId` (`processed_events`, `usage_events` PK).
  Exactly-once is never claimed for the Postgres+Kafka pair.
- **Transactional outbox (ADR-0003):** the event row commits or rolls
  back with the business row. The relay (`OutboxPublisher`) publishes
  through `KafkaPublishService` — bounded retries (max 2, exponential
  backoff with full jitter, `RetryPolicies`) behind the codebase's
  hand-rolled `ServiceCircuitBreaker` (the same breaker the
  metering-service client uses; Resilience4j was not introduced for
  one call site). A crash between broker ack and marking the row
  published causes a redelivery, which is a no-op for consumers.
- **Retries:** only for transient failures, only on idempotent
  operations. Never retry a 4xx, never retry a non-idempotent write.
  Jitter is full jitter (`[0, ceiling]`), so replicas that fail
  together do not retry together.
- **DLQ + replay:** after 3 attempts a usage event lands on
  `metering.usage.dlq` (`MeteringEventConsumer`, `@RetryableTopic`
  backoff 1 s ×2). Replay is manual and audited:
  `scripts/dlq-replay.sh <eventId>` re-publishes the exact payload
  with the original `eventId`. Never replay with a new id.
  `OutboxEvent` records `attempts`/`last_error`; outbox rows are
  never auto-deleted or auto-dead-lettered — a stuck row is visible
  in the outbox-lag gauge and health indicator.

## Timeouts (all in `application.yml`)

| Call | Timeout |
|---|---|
| Kafka producer delivery / request / max-block | 120 s / 30 s / 10 s |
| Kafka consumer max-poll-interval | 300 s |
| Redis | 2 s |
| Tomcat connection | 5 s |
| Metering-service client connect / read | 500 ms / 2 s (ADR-0011) |
| Outbox publish `.get()` | 10 s |

## Graceful shutdown

`server.shutdown=graceful`, `spring.lifecycle.timeout-per-shutdown-phase:
30s`, async executor waits 30 s, k8s `terminationGracePeriodSeconds:
45`. A deploy finishes in-flight requests; a consumer killed
mid-batch re-delivers on restart and the dedup absorbs it.

## Health / readiness

- Liveness: `/actuator/health/liveness` (process alive).
- Readiness: `/actuator/health/readiness` (DB, Redis, Kafka, plus
  outbox lag). `OutboxHealthIndicator` reports DOWN when the oldest
  unpublished row is older than 10 minutes or 1,000 rows are
  unpublished. A stuck relay stops the pod receiving traffic; it does
  not restart the pod.

## Migrations

Flyway, `validate` mode (`ddl-auto: validate`). V4 adds indexes and
the outbox `attempts`/`last_error` columns. Migrations are
additive-only; no constraint changes in this pass.

## Backups / PITR / failover (operational, not implemented here)

- **Backups:** the local stack has a single Postgres with a Docker
  volume and no backup job. Production needs nightly `pg_basebackup`
  (or the managed service's backup) plus WAL archiving for PITR, and
  a tested restore — a backup that has never been restored is a hope,
  not a backup. The ledger's hash chain gives a tamper check on
  restore, but it is not a substitute for a backup.
- **PITR:** with WAL archiving, restore to any point in the retention
  window; the outbox relay then re-publishes any rows whose
  `published_at` is null after the restore point, which is safe
  because consumers deduplicate.
- **Failover:** Patroni-style (managed Postgres with automatic
  failover, or Patroni + etcd) is the documented target. The app
  already tolerates a Postgres outage the right way: readiness goes
  DOWN, the pod leaves rotation, writes fail closed, and the outbox
  holds events until the database returns. What is *not* built: a
  standby, a failover runbook rehearsal, or a read replica. Do not
  present this stack as highly available until those exist.
- **Kafka:** single broker locally, replication factor 1. Production:
  3 brokers, replication factor 3, `min.insync.replicas=2`, and the
  outbox as the durability boundary while the broker is down.
- **Redis:** cache only. Losing Redis loses nothing durable; the
  idempotency Postgres records are the fallback.
