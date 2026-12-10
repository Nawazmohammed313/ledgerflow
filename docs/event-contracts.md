# Event contracts

Kafka topics, payload schemas, and idempotency rules. Every event is
JSON, carries a unique `eventId`, and is published via the transactional
outbox (ADR 0003) — consumers must deduplicate on `eventId`.

## Topics

| Topic | Producer | Consumer | Purpose |
|---|---|---|---|
| `billing.events` | Outbox relay | `BillingEventConsumer` → invoicing | Subscription lifecycle |
| `ledger.postings` | Outbox relay | Ledger (future consumer) | Balanced postings |
| `metering.usage` | API / producers | `MeteringEventConsumer` → metering | Usage events |
| `metering.usage.dlq` | Kafka (retry topic) | Manual / runbook | Poison usage events after 3 attempts |

## Schemas

### `billing.events` — `SUBSCRIPTION_CREATED`

```json
{
  "eventId": "evt_9f2c…",
  "type": "SUBSCRIPTION_CREATED",
  "subscriptionId": "sub_demo_001",
  "customerId": "cust_demo_001",
  "planCode": "PRO_MONTHLY",
  "amountCents": 4999,
  "currency": "USD",
  "occurredAt": "2026-12-09T23:00:00Z"
}
```

Consumer effect: generates the first invoice for the subscription.
Redelivery is a no-op — the `eventId` is recorded in `processed_events`
before the effect is applied twice.

### `metering.usage` — usage event

```json
{
  "eventId": "evt_demo_001",
  "subscriptionId": "sub_demo_001",
  "metric": "api_calls",
  "quantity": 1500,
  "occurredAt": "2026-12-09T23:00:00Z"
}
```

Consumer effect: `MeteringService.ingest()` — the `eventId` is the
primary key of `usage_events`, so a duplicate is rejected by the
database, not just by application logic.

## Idempotency keys

| Surface | Key | Scope | Storage |
|---|---|---|---|
| Mutating REST APIs | `Idempotency-Key` header | (tenant, method + path, key) | Redis 24h TTL + Postgres `idempotency_keys` (unique) |
| Kafka consumers | `eventId` in payload | per topic consumer group | Postgres `processed_events` |
| Metering ingestion | `eventId` in payload/body | global | Postgres `usage_events` PK |

A replay with the same key and the same request body returns the stored
response (`Idempotency-Replayed: true` is the intended header; the
durable record is in `IdempotencyRecord`). A replay with a *different*
body for the same key returns 409 Conflict.

## Ordering and delivery guarantees

- At-least-once delivery everywhere. Exactly-once is achieved by
  idempotent consumers, not by the broker.
- No ordering guarantee across partitions; within a partition, ordering
  is by aggregate id (the Kafka record key is the aggregate id).
- Producer idempotence is enabled (`enable.idempotence=true`, `acks=all`).
- Topics are declared in `TopicConfig` with 6 partitions (was: broker
  auto-create, 1 partition). Local replication factor is 1;
  production must run 3 brokers, replication factor 3,
  `min.insync.replicas=2`.

## Schema versioning and evolution (ADR-0014)

- Topics are versioned by name only when the change is breaking:
  a new `v2` topic (e.g. `billing.events.v2`), never an in-place
  rewrite of a topic's contract.
- **Backwards-compatible changes** (add an optional field, add a new
  event `type`, widen an enum): allowed in place. Consumers ignore
  unknown fields and unknown `type` values (log and skip, never crash).
- **Breaking changes** (rename/remove a field, change a field's type
  or meaning, make an optional field required, change the record key):
  require a new topic version, a dual-publish period, and a consumer
  migration — the old topic is retired only after every consumer has
  moved.
- **Schema registry is a future step, not a current one:** there is
  no registry in the local stack; these rules are enforced by code
  review and by the tests on the consumer side. Do not claim a
  registry exists.

## Correlation propagation

Every event carries `eventId` and `correlationId`. The correlation id
is the same value as the HTTP `X-Correlation-Id` that triggered the
write: `CorrelationIdFilter` generates one per request (or echoes the
caller's), the outbox relay stamps it onto the Kafka record headers
(`KafkaPublishService`), and consumers restore it into MDC, so one
id links the REST request, the outbox row, the Kafka record, and the
consumer's logs. The trace id is separate: OpenTelemetry spans
(`traceId`/`spanId` in the log pattern) cover the in-process and
Kafka-client hops.

## Where synchronous REST is the right choice (ADR-0014)

Events are used where fan-out adds value; the synchronous call is
kept where the caller needs the answer now:

| Flow | Choice | Why |
|---|---|---|
| Ledger posting validation + commit | **Sync REST** | A posting that fails validation must fail the caller's request — an async "maybe it posted" is a correctness bug |
| Subscription creation response | **Sync REST** | The caller needs the subscription id and the first invoice now; the `SUBSCRIPTION_CREATED` event is fan-out, not the response |
| Metering ingest write | **Sync REST** | The producer needs the 202/duplicate answer before moving on; the Kafka consumer is a second ingest path, not the only one |
| Billing events (`billing.events`, `ledger.postings`) | **Async via outbox** | Invoicing, ledger consumption, and the future ledger-agent can each consume independently without coupling to the write path |
| Usage events (`metering.usage`) | **Async via Kafka** | High-volume, partitionable by subscription, and the consumer's dedup makes redelivery safe |

The rule: if the caller needs to know whether it worked, it is
synchronous; if other systems need to know that it happened, it is
an event.
