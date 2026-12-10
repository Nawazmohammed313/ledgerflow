# Service map — LedgerFlow

How LedgerFlow is deployed, who owns what, and how the services talk.
The decision behind this map is ADR 0010; the metering extraction is
ADR 0011; the (not built) agent boundary is ADR 0012.

## Deployables

| Service | Module / dir | Port | Tech | Own data | Health | Metrics job |
|---|---|---|---|---|---|---|
| `ledgerflow-app` (billing API) | `ledgerflow-app/` | 8080 | Java 21 / Spring Boot 3 | Postgres `ledgerflow` (shared by the app's modules, ADR 0006) | `/actuator/health` | `ledgerflow-app` |
| `metering-service` | `metering-service/` | 8081 | Java 21 / Spring Boot 3 | Postgres `ledgerflow_metering` (`usage_events` only) | `/actuator/health` | `ledgerflow-metering-service` |
| `dashboard` | `frontend/` | 3000 (mapped 3002) | Next.js 14 | None — calls the API | Next.js built-in | — |
| `postgres` / `postgres-metering` | Compose only | 5432 / 5433 | Postgres 16 | One DB per backend service | `pg_isready` | — |
| `kafka` | Compose only | 9092 | Kafka 3.7 (KRaft) | Topics, see below | topic list | — |
| `redis` | Compose only | 6379 | Redis 7 | Idempotency cache (not source of truth) | `PING` | — |
| `prometheus` / `grafana` | `observability/` | 9090 / 3001 | Prometheus / Grafana | Scraped metrics | — | — |

**Fleet size: 2 backend services + dashboard.** Not six. The five
domain modules are not five services; see ADR 0010 for the per-module
reasoning and extraction triggers.

## Ownership (module → service)

| Module | Service | Notes |
|---|---|---|
| `billing-core` (subscriptions, plans, proration) | `ledgerflow-app` | Transaction root with the outbox; stays put (ADR 0010) |
| `invoicing` | `ledgerflow-app` | Consumes `SUBSCRIPTION_CREATED`; stays put |
| `ledger` (double-entry, hash chain) | `ledgerflow-app` | Money invariant; stays put — see "Ledger extraction path" below |
| `reconciliation` | `ledgerflow-app` | Batch matching; stays put |
| `metering` (library) | `metering-service` (+ in-process in the monolith shape) | The one extracted service (ADR 0011) |
| `ledgerflow-app` (wiring, outbox, consumers, idempotency) | `ledgerflow-app` | Owns cross-cutting wiring; the metering consumer here is disabled in the split shape |

## Communication

```
dashboard ──REST──▶ ledgerflow-app:8080 ──REST (read-only)──▶ metering-service:8081
                         │  outbox                        ▲
                         ▼                                │ POST /api/v1/metering/events
                       Kafka ──billing.events──▶ (invoicing, in-app)
                             ──ledger.postings──▶ (ledger, in-app)
                             ──metering.usage──▶ metering-service (split) / in-app (monolith)
                             ──metering.usage.dlq──▶ manual review
ledgerflow-app ──JDBC──▶ postgres:5432/ledgerflow
metering-service ──JDBC──▶ postgres-metering:5432/ledgerflow_metering
both ──Redis──▶ redis:6379 (idempotency cache; Postgres is the guarantee)
```

- **Synchronous (REST):** billing → metering usage-total reads only
  (`MeteringServiceClient`: connect 500 ms, read 2 s, ≤2 retries on
  5xx/I-O only, circuit breaker 5 failures / 30 s open). The client
  authenticates with a pre-shared `X-Service-Token` (ADR 0011
  addendum); the metering service enforces it and fails closed with
  no token configured. No synchronous writes cross a service boundary.
- **Asynchronous (Kafka):** all cross-service effects. Outbox
  publishing (ADR 0003), at-least-once delivery, idempotent
  consumers on `eventId` (ADR 0004), DLQ after 3 attempts.
- **No gateway, no service mesh.** The dashboard calls the app
  directly; services address each other by Compose/K8s DNS name
  (`metering-service:8081`). A gateway is a documented future step
  (ADR 0010), not a wired component — nothing here pretends one
  exists.
- **No cross-database reads.** Services never read each other's
  tables. If billing needs usage, it calls metering's API.

## Scaling

| Service | Scale by | How |
|---|---|---|
| `ledgerflow-app` | Billing writes, interactive | Replicas behind one Service; outbox relay is single-writer-safe (`SKIP LOCKED`) |
| `metering-service` | Usage-event volume | Replicas + Kafka consumer concurrency; its Postgres scales by retention, not by billing load |
| `dashboard` | Operator sessions | Stateless; replicas freely |

## Failure modes across the boundary

| Failure | Behaviour |
|---|---|
| metering-service down | Usage-total queries return 503 (`MeteringUnavailableException`); billing writes continue; usage events buffer in Kafka / are rejected at the metering edge with a retryable error, never silently dropped |
| metering-service slow | Client read timeout (2 s) trips; breaker opens after 5 failures; billing degrades instead of queueing behind metering |
| Kafka down | Outbox rows accumulate; relay retries; API stays up (ADR 0003) |
| postgres-metering down | Metering ingest fails fast; billing unaffected |
| postgres (app) down | Billing API down; metering-service keeps ingesting (its DB is separate) — usage recorded during a billing outage is still there when billing returns |

## Ledger extraction path (migration, not done)

If ledger read/write volume diverges from billing, the ledger leaves
the app via the outbox, not via a shared table:

1. Billing stops writing `ledger_entries` directly; it publishes
   `ledger.postings` from the outbox (already a topic).
2. A new `ledger-service` owns `ledger_entries` /
   `ledger_entry_lines`, the hash chain, and the balance invariant,
   consuming `ledger.postings` idempotently.
3. Billing reads balances via the ledger service's API; the ledger
   service never calls billing synchronously on its write path.
4. Until then, the ledger stays in the app — the split is a trigger
   and a mechanism, not a diagram.

## ledger-agent (queued, not built)

See ADR 0012. The agent will be a separate service, a client of
these APIs, with a tool-calling boundary and a human approval gate
on every acting tool. It is not in this repo and not in this map
as a deployable.
