# ADR-0014: Scalability, reliability, observability

Date: December 2026. Status: Accepted.

## Context

LedgerFlow v0.1 proved the domain (billing, ledger, reconciliation)
but was a single-replica demo stack: topics auto-created with 1
partition, list endpoints unbounded, no tracing, no alert rules, and
the observability doc honestly listed what was *not* wired up. This
ADR records the pass that makes the service scalable, reliable, and
observable without changing any business rule. Related: ADR-0010
(service boundaries), ADR-0011 (metering-service extraction),
ADR-0012 (ledger-agent boundary — the agent consumes these events, it
does not change them), ADR-0013 (real authentication/authorisation —
auth is that pass's work, not this one's; this ADR only notes where
the new endpoints sit under the existing `@PreAuthorize` rules).

## Decision

### Stateless, horizontally scalable

- The app holds no in-memory state: idempotency lives in Redis +
  Postgres, the outbox in Postgres, auth is stateless JWT. Any replica
  can serve any request.
- `k8s/` (see `k8s/README.md`): HPA 2–6 replicas on CPU 70% /
  memory 80%, PodDisruptionBudget `minAvailable: 1`,
  `terminationGracePeriodSeconds: 45` to match
  `server.shutdown=graceful`. The Deployments themselves are the
  service-boundaries pass's (ADR-0010/0011); this ADR adds only the
  scaling layer (`k8s/scaling.yaml`).
- Connection pooling: HikariCP max 20 / min-idle 5, connection timeout
  5 s, max lifetime 30 min, leak detection 30 s (`application.yml`).
  Tomcat threads capped at 100, max connections 1,000.
- Kafka: topics are now declared in `TopicConfig` with 6 partitions
  (was: broker auto-create, 1 partition). The record key is the
  aggregate id — ordering per aggregate, parallelism across aggregates.
  Local replication factor is 1; production must run 3 brokers with
  replication factor 3 and `min.insync.replicas=2`.

### Indexed queries, pagination

- Flyway V4 adds the hot-path indexes (`docs/scalability.md` has the
  index → query map): subscriptions by (tenant, status) and
  (tenant, created_at, id); invoices by (subscription, created_at);
  usage by (subscription, metric, occurred_at); bank transactions by
  (status, value_date); ledger lines by entry.
- List endpoints are bounded (max 100). The hot lists use cursor
  pagination (`billing.CursorPage`: opaque `(created_at, id)` keyset,
  limit+1 trick) — `GET /api/v1/subscriptions/page`. The admin invoice
  list uses a bounded offset page (`GET /api/v1/invoices/page`) and
  says so; offset is acceptable there because it is an operator list,
  not a hot read path.

### Caching (Redis, TTL + invalidation)

- Only the dashboard summary is cached (`DashboardSummaryCache`,
  30 s TTL, single key). It is the most expensive read and the
  dashboard polls it; 30 s of staleness is acceptable for a summary.
- Money reads are never cached: ledger balances, hash-chain
  verification, and single-subscription reads always hit Postgres.
- Redis is a cache, never a source of truth: every cache access fails
  open to computing directly, and the failure is logged. The
  idempotency filter's Postgres fallback (ADR-0007) is the same
  pattern, one layer down.

### Backpressure and bounded queues

- Outbox relay batch is 100 rows, poll 1 s, `FOR UPDATE SKIP LOCKED`
  (two relay replicas never claim the same row). Kafka consumer
  `max-poll-records: 50`, listener concurrency 3.
- Async work runs on a bounded executor (`AsyncConfig`: core 4 /
  max 8, queue 100, `CallerRunsPolicy`) — a full queue slows the
  producer instead of growing memory without bound.
- Batch ingest stays capped at 100 events per request.

### Reliability

- At-least-once delivery + idempotent consumers (unchanged, ADR-0003/
  0004). The relay now publishes through `KafkaPublishService`:
  bounded retries (max 2, exponential backoff with full jitter —
  `RetryPolicies`) behind the codebase's existing hand-rolled
  `ServiceCircuitBreaker`. Resilience4j was *not* introduced here:
  the metering-service client already uses the hand-rolled breaker,
  and one breaker implementation per codebase is easier to review
  than two. `OutboxEvent` gains `attempts`/`last_error` so a stuck
  row is visible instead of silently retried.
- Timeouts everywhere: Kafka producer delivery 120 s / request 30 s /
  max-block 10 s; consumer max-poll-interval 300 s; Redis 2 s;
  Tomcat connection timeout 5 s; metering client timeouts unchanged
  (ADR-0011).
- Graceful shutdown: `server.shutdown=graceful`,
  `spring.lifecycle.timeout-per-shutdown-phase=30s`, executor waits
  30 s. A deploy does not drop an in-flight request or a replay.
- Health/readiness: `management.endpoint.health.probes.enabled`
  exposes `/actuator/health/liveness` and `/readiness`. The
  `OutboxHealthIndicator` reports DOWN when the oldest unpublished
  row is older than 10 minutes or 1,000 rows are unpublished — a
  stuck relay stops the pod receiving traffic instead of serving
  stale reads. Liveness is unaffected: restarting the pod would only
  make relay lag worse.
- Backups / failover: Postgres is a single local instance; PITR and
  Patroni-style failover are documented in `docs/reliability.md` as
  operational requirements, not claimed as implemented.

### Observability

- Structured logfmt via `logback-spring.xml`: every line carries
  `correlationId` (from `CorrelationIdFilter`, `HIGHEST_PRECEDENCE`,
  ahead of tenant/idempotency filters; the same value is copied into
  outbox event envelopes) plus `traceId`/`spanId` once tracing is on.
- OpenTelemetry tracing is wired (`micrometer-tracing-bridge-otel` +
  OTLP exporter, Jaeger all-in-one in docker-compose, 100% sampling
  locally / 10% in the k8s ConfigMap). The `micrometer-registry-
  prometheus` dependency was missing from this module — the
  `/actuator/prometheus` endpoint it serves could not have worked —
  and is added here.
- Metrics (`LedgerflowMetrics`): outbox published/failed counters,
  DLQ arrivals, and the two gauges the alerts fire on (unpublished
  depth, oldest unpublished age). Tags are outcome-only, never a
  tenant, subscription, or event id. HTTP/JVM/Hikari meters come from
  Boot/Micrometer automatically.
- Alerts (`observability/alert-rules.yml`, wired into Prometheus):
  app down, outbox lag/age, 5xx rate > 1%, p99 > 300 ms, DLQ
  arrivals. Each links to its runbook section (`docs/alerts.md`).
  Kafka consumer lag has no alert: the app does not export a lag
  metric, and this ADR does not fake one.

### Sync vs async (event-driven where necessary)

| Flow | Choice | Why |
|---|---|---|
| Ledger posting validation + balance | Sync, one tx | Money correctness; a posting must balance *now* |
| Subscription create response | Sync, one tx | Caller needs the subscription, not an eventual promise |
| Subscription/invoice fan-out | Async, outbox → Kafka | Dunning, invoicing, dashboards must not block billing writes |
| Metering ingest (REST) | Sync write to Postgres | The write *is* the record; aggregation follows from it |
| Aggregation (sync mode) / async mode | See ADR-0011 | Split point already decided there |
| Reconciliation match run | Sync request, batch job inside | Operator-triggered; result is the response |
| DLQ replay | Manual, audited | Automatic retry would spin on a poison event |

## Consequences

- The API surface grows by additive endpoints only (`/page`,
  bounded `limit` params); existing clients are unaffected.
- The relay is now the only Kafka publisher for billing events; a
  direct publish would bypass the outbox and is a code-review failure.
- Operators get paging alerts instead of silent lag; the runbooks
  gain a chaos-test script (`scripts/chaos-test.sh`) that proves the
  failure behaviour on the local stack.

## Gaps (honest, not deferred silently)

- HPA scales on CPU/memory only; outbox-lag-based scaling needs a
  Prometheus adapter for custom metrics.
- No Kafka consumer-lag metric or alert; no read replicas; single
  broker locally; no multi-region story. All are documented in
  `docs/scalability.md` / `docs/reliability.md`, not claimed.
- Tracing is wired but sampling and the Jaeger backend are local-dev
  grade; production needs a real collector and retention policy.
