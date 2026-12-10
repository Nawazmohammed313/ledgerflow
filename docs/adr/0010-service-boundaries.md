# ADR 0010 — Service boundaries: microservices where they add value

- Status: Accepted
- Date: 2026-12-10
- Supersedes: nothing; extends ADR 0006 (shared Postgres, modular monolith)

## Context

LedgerFlow has five domain modules — billing-core, invoicing, ledger,
reconciliation, metering — plus the `ledgerflow-app` wiring module. They
already have separate Maven modules, separate packages, and separate
tests, but they deploy as one Spring Boot process sharing one Postgres
database (ADR 0006). The question this ADR answers is: which of these
becomes a separately deployable service, when, and why — and which
stays in the monolith, with the reason stated rather than assumed.

The governing rule is: **a split must be justified by a difference in
scaling, failure isolation, team ownership, or data model — not by the
shape of the code.** A module boundary is not by itself a service
boundary. Splitting without such a difference buys distributed
transactions, network latency, and operational cost, and sells nothing.

## Decision — the service map

| # | Service (deployable) | Owns | Data | Scales with | Failure blast radius |
|---|---|---|---|---|---|
| 1 | `ledgerflow-app` — billing API | Subscriptions, plans, proration; invoicing; ledger postings; reconciliation; outbox relay; idempotency | `ledgerflow` DB (shared, see below) | Billing writes (interactive, bursty) | Billing API down = no new subscriptions/invoices |
| 2 | `metering-service` — usage ingestion | Usage events, per-subscription totals | Own DB `ledgerflow_metering` (`usage_events` only) | Usage-event volume (high, spiky, machine-generated) | Metering down = usage ingestion pauses; billing writes unaffected |
| 3 | `frontend` (dashboard) | Read-only operator UI | None (calls the API) | Operator sessions | UI down = no dashboard; API unaffected |

Services 1 and 2 are the whole deployable fleet in v0.1.1. That is
deliberate: **two backend services, not six.** The remaining modules
stay inside `ledgerflow-app` for the reasons in the next section, and
each has a named trigger for extraction.

### What is split now, and why: metering

Metering is extracted first (ADR 0011) because it is the only module
where all four split criteria point the same way:

- **Scaling:** usage ingestion is machine-generated and spiky; billing
  writes are human-paced. One metering flood must not require scaling
  the billing API, and scaling the billing API must not duplicate
  metering consumers.
- **Failure isolation:** a poison usage event, a metering consumer
  stall, or a metering DB slowdown must not take down subscription
  creation or invoice payment. In the monolith they share a process,
  a connection pool, and a fate.
- **Data model:** metering's data is an append-only event log keyed by
  `eventId`; it needs no joins to billing tables at write time. Its
  reads (totals per subscription) are served over HTTP from the
  billing side, never by SQL across the boundary.
- **Ownership:** metering is the natural owner of the
  `metering.usage` / `metering.usage.dlq` topics and of the ingestion
  contract (`docs/event-contracts.md`).

### What stays in the monolith, and why

| Module | Why it stays in `ledgerflow-app` | Extraction trigger |
|---|---|---|
| billing-core | It is the transaction root: subscription + outbox row commit atomically (ADR 0003). Splitting it from the outbox would reintroduce the dual-write the outbox exists to remove. | A second writer of subscriptions, or a need to scale subscription reads independently. |
| invoicing | Invoice generation is the synchronous consumer of `SUBSCRIPTION_CREATED`; it shares the subscription transaction's invariants (amount, currency, state machine) and is tiny. A network hop between "subscription created" and "first invoice exists" adds latency to the flow users see first. | Invoice volume or a separate invoicing team; or PDF/rendering workload (CPU-bound, like centledger's parser). |
| ledger | The ledger is the money invariant: postings must balance, be hash-chained, and be append-only. Today the ledger writes in the same transaction as the business change it records. A separate ledger service turns every posting into a distributed transaction or a saga with compensating reversals — the most dangerous split in the system. | Ledger read/write volume diverging from billing (e.g. audit-heavy reads), at which point the split is via the outbox: billing publishes `ledger.postings`, the ledger service owns `ledger_entries`, and billing never writes ledger tables directly. See `docs/service-map.md` § "Ledger extraction path". |
| reconciliation | Batch-oriented, low-frequency (bank-feed imports), reads invoices + bank transactions. It has no scaling need today and its matching logic benefits from local joins. | Bank-feed volume or a move to continuous/streaming matching. |

### Data: one shared DB for the app, one own DB for metering

- `ledgerflow-app` keeps the shared `ledgerflow` database (ADR 0006
  still applies inside the app). Module tables remain separated by
  code discipline: no module reads another module's tables with SQL;
  cross-module reads go through the owning module's service or, after
  a split, through its API / events.
- `metering-service` owns `ledgerflow_metering`, a separate database
  on a separate Postgres service in Compose (`postgres-metering`).
  It owns exactly one table, `usage_events`. The migration lives in
  the service (`metering-service/src/main/resources/db/migration/
  metering/V1__usage_events.sql`) and is the service's, not the app's.
- The two databases never join. The billing side learns usage totals
  by calling `GET /api/v1/metering/subscriptions/{id}/usage` on the
  metering service through `MeteringServiceClient` (timeouts, retries,
  circuit breaker; see ADR 0011). If metering is down, billing
  degrades — it never fails a billing write for a metering read.

### Communication

- **Synchronous (REST):** billing → metering usage-total queries
  only. Reads, never writes: metering writes arrive via Kafka or via
  the metering service's own REST endpoint, never via a billing-side
  write into metering tables.
- **Asynchronous (Kafka):** `billing.events` (subscription lifecycle),
  `ledger.postings`, `metering.usage` + `.dlq`. All cross-service
  effects that must survive a crash go through the outbox (ADR 0003)
  and idempotent consumers (ADR 0004). No service calls another
  service synchronously on a write path that must not be lost.
- **No API gateway is wired.** The dashboard calls the app directly
  (`NEXT_PUBLIC_API_BASE_URL`). A gateway (Spring Cloud Gateway or
  equivalent) is the documented next step when a second public-facing
  service needs routing, auth termination, or rate limiting in one
  place — it is not faked in Compose or in the docs as if it existed.
  Service discovery is likewise not wired: services address each
  other by Compose/Kubernetes service name (`http://metering-service:
  8081`, `metering-service:8081` in K8s), which is service discovery
  by DNS, the only kind this deployment needs.

### Deployment and operations (per service)

Each deployable has, or is required to have before it is called a
service: its own Dockerfile, its own Compose service, its own K8s
Deployment + Service, its own health/readiness endpoints
(`/actuator/health`, liveness vs readiness), and its own Prometheus
scrape job. Both backend services expose the same actuator surface;
the metering service additionally exposes its own counters
(`metering.events.ingested`, DLQ count) under its own job name so a
metering outage is visible as a metering outage, not as noise on the
billing dashboard.

### Resilience between services

- Timeouts: connect 500 ms, read 2 s on the billing → metering
  client (defaults; env-overridable). A slow metering service must
  fail fast, not hold a billing thread.
- Retries: at most 2 retries, exponential backoff with jitter, on
  5xx / I/O failures only — never on 4xx, never on a request that may
  already have had an effect (metering reads are safe to retry;
  metering ingest is idempotent on `eventId`, so a retried ingest is
  a duplicate, not a double-count).
- Circuit breaker: 5 consecutive failures open the breaker for 30 s;
  while open, calls fail fast with `MeteringUnavailableException`
  and the caller degrades. Half-open probes with a single request.
- Bulkhead: the metering client runs on the caller's thread but with
  its own connect/read timeouts; the metering service has its own
  connection pool and its own Kafka consumer group, so a metering
  backlog cannot starve billing's pool.
- DLQ: poison usage events still go to `metering.usage.dlq` after 3
  attempts (now owned by the metering service's consumer).
- Idempotent consumers: unchanged — `eventId` dedup on every
  consumer, in every service.

## Alternatives considered

- **Split all five modules into five services now (rejected):** the
  textbook shape, but each split converts a local transaction into a
  saga, adds a network hop to the subscription → invoice → ledger
  flow, and multiplies the operational surface (5 databases, 5
  deployments, 5 health checks) for a portfolio system with no
  traffic and no second team. The cost is paid on day one; the
  benefit arrives only if a module's scaling or failure profile
  diverges, which is what the triggers above watch for.
- **Stay a pure modular monolith (rejected as the end state):**
  metering's ingest profile genuinely differs, and the monolith
  gives it no failure isolation. The monolith remains the right
  shape for billing-core/invoicing/ledger/reconciliation today, but
  "one process" is a decision with a review trigger, not a default.
- **Shared database across the split (rejected):** a split that
  shares a database is a distributed monolith — it pays the network
  cost without buying failure isolation or independent deployment.
  Metering gets its own database or it is not a split.

## Consequences

- The fleet is 2 backend services + dashboard. A reviewer can
  see the whole map in `docs/service-map.md` without a whiteboard.
- The subscription → invoice → ledger flow stays atomic inside one
  service; the only cross-service call on a billing path is a
  read-only usage query that degrades.
- Each future split has a named trigger and a named mechanism
  (outbox for ledger, CPU-bound extraction for invoicing), so the
  architecture can evolve without a rewrite.
- The default `docker compose up` still runs the monolith shape
  (metering in-process); the split shape is opt-in
  (`docker-compose.split.yml`, profile `split`). Both shapes are
  real and both are tested by the same module tests; neither is a
  diagram-only service.
