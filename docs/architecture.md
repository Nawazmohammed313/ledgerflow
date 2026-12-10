# Architecture (C4-style)

## Level 1 — System context

```
  ┌──────────────┐      REST / dashboard       ┌──────────────────┐
  │  Operator /  │ ───────────────────────────► │   LedgerFlow     │
  │  reviewer    │ ◄─────────────────────────── │   (this system)  │
  │             │      MRR · match rate · p99  └────────┬─────────┘
  └──────────────┘                                       │
                              ┌──────────────────────────┼──────────────────────────┐
                              ▼                          ▼                          ▼
                    ┌───────────────┐        ┌──────────────────┐        ┌──────────────┐
                    │ Bank feeds    │        │ Payment provider │        │ Usage sources│
                    │ (CSV / file   │        │ (Stripe — NOT    │        │ (API clients │
                    │  import, demo │        │  integrated, see │        │  sending     │
                    │  data only)   │        │  payments-ext.)  │        │  usage events)│
                    └───────────────┘        └──────────────────┘        └──────────────┘
```

LedgerFlow is the billing system of record for a (synthetic) SaaS
business: it takes subscriptions and usage in, and produces invoices,
ledger postings, and reconciliation outcomes.

## Level 2 — Containers

```
                         ┌─────────────────────┐
                         │  Next.js Dashboard  │  MRR · match rate
                         │  (frontend/)        │  p99 · exceptions
                         └──────────┬──────────┘
                                    │ REST
                         ┌──────────▼──────────┐
                         │  ledgerflow-app     │  REST controllers
                         │  (Spring Boot)      │  Idempotency-Key filter
                         └──────┬──────┬───────┘
              ┌─────────────────┘      └─────────────────┐
              ▼                                          ▼
   ┌──────────────────┐   outbox    ┌─────────────────────────┐
   │  billing-core    │ ──────────► │  Kafka                  │
   │  subscriptions,  │  (tx)       │  billing.events         │
   │  catalogue,      │             │  ledger.postings        │
   │  pricing,        │             │  metering.usage (DLQ)   │
   │  proration       │             └──────┬──────────────────┘
   └────────┬─────────┘                    │ idempotent consumers
            │                              ▼
   ┌────────▼─────────┐   ┌──────────────┐  ┌──────────────────┐
   │  invoicing       │   │  ledger      │  │  reconciliation  │
   │  invoices,       │   │  double-     │  │  two-phase match │
   │  state machine   │   │  entry, hash │  │  exceptions queue│
   └────────┬─────────┘   │  -chained    │  └────────┬─────────┘
            │             └──────┬───────┘           │
            │  ┌────────────────▼──┐                │
            └─►│  metering         │◄───────────────┘
               │  usage ingestion  │
               └───────────────────┘
   ┌──────────────────────────────────────────────────────────┐
   │  PostgreSQL (ledger, billing, outbox) · Redis (idem.)    │
   │  Prometheus + Grafana (observability/)                   │
   └──────────────────────────────────────────────────────────┘
```

One Postgres database is shared by all modules (modular monolith —
ADR 0006), with one exception: the metering service owns its own
database (`ledgerflow_metering`) when it runs as its own deployable.
Kafka, Redis, Prometheus and Grafana run in Docker Compose. The
service map — which modules are services, which stay in the app, and
why — is [`docs/service-map.md`](service-map.md); the boundary
decisions are ADR 0010 (service boundaries), ADR 0011 (metering
extraction), and ADR 0012 (ledger-agent boundary, not built).

### Split shape — metering-service (ADR 0011)

The diagram above is the default (monolith) shape, where metering
runs in-process. The split shape extracts metering into its own
deployable; the domain code does not move (the `metering` library
module is shared), only the deployment does:

```
   ledgerflow-app:8080 --REST (read-only usage totals)--> metering-service:8081
        |  MeteringServiceClient: 500 ms connect / 2 s read timeout,
        |  <=2 retries (5xx/I-O only), circuit breaker 5 failures / 30 s
        |  -- metering down => 503 on usage queries, billing writes unaffected
        v
   Kafka metering.usage --> metering-service consumer (group ledgerflow-metering)
                            retry x3 -> metering.usage.dlq
   metering-service --JDBC--> postgres-metering:5432/ledgerflow_metering (usage_events only)

   Run it: docker compose -f docker-compose.yml -f docker-compose.split.yml \
             --profile split up --build
```

In the split shape the app's in-process metering consumer is disabled
(`LEDGERFLOW_METERING_CONSUMER_ENABLED=false`) — the two consumers
share one group and must never run at once. Kubernetes manifests for
both services are in `k8s/` (Deployments + Services + ConfigMaps;
Postgres/Kafka/Redis are platform-provided, not in the manifests).
There is no API gateway wired: the dashboard calls the app directly
and services address each other by DNS name (ADR 0010).

## Level 3 — Components (ledgerflow-app)

| Component | Responsibility | Key file |
|---|---|---|
| REST controllers | Subscriptions, invoices, ledger, metering, reconciliation, dashboard | `billing-core/…/SubscriptionController.java`, `ledger/…/LedgerController.java`, … |
| `TenantFilter` | `X-Tenant-Id` resolution + validation, per-request cleanup | `ledgerflow-app/…/web/TenantFilter.java` |
| `IdempotencyService` | Redis fast path + Postgres durable record | `ledgerflow-app/…/idempotency/IdempotencyService.java` |
| `OutboxPublisher` | Polling relay, `SKIP LOCKED`, at-least-once | `ledgerflow-app/…/outbox/OutboxPublisher.java` |
| Consumers | `BillingEventConsumer`, `MeteringEventConsumer` (+ DLQ) | `ledgerflow-app/…/kafka/` |
| `GlobalExceptionHandler` | Single `{ "error" }` envelope, 409/422 mapping | `ledgerflow-app/…/web/GlobalExceptionHandler.java` |

## State machines

**Subscription:** `TRIALING → ACTIVE → PAST_DUE → CANCELLED`
(`ACTIVE → CANCELLED`, `PAST_DUE → ACTIVE` also allowed; `CANCELLED`
is terminal). Enforced in `SubscriptionStatus`.

**Invoice:** `DRAFT → OPEN → PAID | VOID` (both `PAID` and `VOID`
terminal). Enforced in `InvoiceStatus`.

Illegal transitions throw and map to HTTP 409 — see
`docs/testing.md` for the tests that pin each transition.

## Invariants

1. **Money is integer cents.** `Money` (ledger module) holds a `long`
   `amountCents` and an ISO currency code. No floating point in money paths.
2. **Ledger postings balance.** `LedgerService.post()` rejects any posting
   where sum(debits) != sum(credits) before any row is written.
3. **Ledger is append-only.** No UPDATE/DELETE on `ledger_entries`;
   corrections are reversing entries. Each entry is hash-chained to the
   previous one.
4. **Events are never lost or phantom.** Business row + outbox row commit
   in one transaction; the relay publishes afterwards (at-least-once).
5. **Retries are safe.** `Idempotency-Key` on mutating endpoints;
   `eventId` deduplication on consumers.
6. **State machines are explicit.** The allowed graph lives in the enum,
   not in scattered if-statements.
7. **Reconciliation never silently mis-posts.** Heuristic matches below
   0.80 confidence go to the exceptions queue, never auto-posted.
8. **Tenant scoping is partial in v0.1.** Subscriptions are
   tenant-scoped; ledger/invoicing/reconciliation are not yet (ADR 0006).

## Request flow: create subscription

```
POST /api/v1/subscriptions (Idempotency-Key, X-Tenant-Id)
  -> TenantFilter: resolve + validate tenant
  -> IdempotencyService: replay? return stored response : proceed
  -> SubscriptionService.create(): validate plan, persist subscription
     + outbox row (SUBSCRIPTION_CREATED) in the same transaction
  -> OutboxPublisher: publish to billing.events
  -> InvoiceConsumer: generate first invoice (idempotent on eventId)
  -> LedgerConsumer: post initial ledger entry (balanced, hash-chained)
```

## Failure modes

| Failure | Behaviour |
|---|---|
| Kafka down | Outbox rows accumulate; relay retries with backoff; API stays up |
| Consumer crash mid-processing | At-least-once redelivery; `eventId` dedup prevents double effect |
| Duplicate POST | Idempotency replay returns stored response |
| Unbalanced posting | Rejected pre-commit, HTTP 422, nothing written |
| Unmatched bank transaction | Exceptions queue, never auto-posted |
| Poison usage event | After 3 attempts, DLQ topic `metering.usage.dlq` |
| Hash-chain verification fails | `verify-chain` returns false — investigate, never recompute hashes |

## Schema

Migrations live in `ledgerflow-app/src/main/resources/db/migration/`
(Flyway: `V1` core schema, `V2` outbox + idempotency, `V3` tenant id).
Full data model: `docs/data-model.md`. Event contracts:
`docs/event-contracts.md`.
