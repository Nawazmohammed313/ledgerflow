# Scalability (LedgerFlow)

Decisions: ADR-0014. Load-test method: `docs/load-testing.md`
(targets only — no benchmark has been run yet).

## Stateless services, horizontal scaling

The app holds no in-memory state. Idempotency lives in Redis +
Postgres, the outbox in Postgres, auth is stateless JWT (ADR-0013).
Any replica can serve any request. Kubernetes: HPA 2–6 replicas on
CPU 70% / memory 80% for the app and CPU 70% only for the
metering-service (`k8s/scaling.yaml`), PodDisruptionBudget
`minAvailable: 1`. The Deployments are the service-boundaries pass's
(ADR-0010/0011); this pass adds only the scaling layer.

## Connection pooling

HikariCP: max 20, min-idle 5, connection timeout 5 s, max lifetime
30 min, leak detection 30 s. Tomcat: threads max 100, min-spare 10,
max connections 1,000, connection timeout 5 s. If the pool saturates,
the leak-detection log — not a silent queue — is the first signal.

## Indexes (Flyway V4) — the hot paths never full-scan

| Index | Query it serves |
|---|---|
| `subscriptions (tenant_id, status)` | Dashboard MRR, active-subscription counts |
| `subscriptions (tenant_id, created_at, id)` | Cursor-paginated subscription list |
| `invoices (subscription_id, created_at DESC, id)` | Invoice list by subscription |
| `usage_events (subscription_id, metric, occurred_at)` | Metering usage reads |
| `bank_transactions (status, value_date)` | Reconciliation exception queue, match runs |
| `ledger_entry_lines (entry_id)` | Balance computation (walks lines by entry) |
| `outbox_events (created_at) WHERE published_at IS NULL` | Relay claim query (pre-existing, V2) |

The hash-chain verification is a batch walk, not a request path, and
is not load-tested as one.

## Pagination

- Hot lists use cursor pagination (`billing.CursorPage`): opaque
  `(created_at, id)` keyset, limit+1 trick, page size capped at 100.
  `GET /api/v1/subscriptions/page?limit=50&cursor=…`. A malformed
  cursor is a 400. Cursors are stable under concurrent inserts;
  offset pages are not.
- The admin invoice list uses a bounded offset page
  (`GET /api/v1/invoices/page?page=0&size=50`, size capped at 100):
  acceptable for an operator list, not a hot path.
- Plain list endpoints take a bounded `limit` (default 100, max 100).

## Caching (Redis)

| Cached | TTL | Invalidation | Never cached |
|---|---|---|---|
| Dashboard summary | 30 s | TTL only (no single write owns it) | Ledger balances, hash-chain verification, single-subscription reads |

A 30 s stale summary is acceptable; a stale balance would be a
correctness bug. Redis failures fail open to computing directly
(`DashboardSummaryCache`), logged. The idempotency filter's Postgres
fallback (ADR-0007) is the same pattern one layer down.

## Kafka partitioning

Topics are declared in `TopicConfig` with 6 partitions (was: broker
auto-create, 1 partition). The record key is the aggregate id:
ordering per aggregate, parallelism across aggregates, up to 6
consumer threads per topic. Local replication factor is 1;
production must run 3 brokers with replication factor 3 and
`min.insync.replicas=2`. Producer: idempotence on, `acks=all`,
delivery timeout 120 s.

## Backpressure / bounded queues

- Outbox relay: batch 100, poll 1 s, `FOR UPDATE SKIP LOCKED`.
- Kafka consumer: `max-poll-records: 50`, `max-poll-interval-ms:
  300000`, listener concurrency 3.
- Async executor (`AsyncConfig`): core 4 / max 8, queue 100,
  `CallerRunsPolicy` — a full queue slows the producer instead of
  growing memory without bound.
- Batch ingest capped at 100 events per request.

## Async vs sync

Sync where correctness needs it (ledger posting validation,
subscription creation response, metering ingest write); async where
fan-out adds value (subscription/invoice events via the outbox).
The full table is in ADR-0014.

## What would scale next (not done here)

- HPA on outbox lag needs a Prometheus adapter for custom metrics.
- Read replicas for the dashboard/analytics reads; single Postgres
  today, and the load-test notes say so.
- More Kafka partitions (and consumer concurrency) only after
  measuring consumer lag — 6 partitions is a starting point, not a
  tuned number.
