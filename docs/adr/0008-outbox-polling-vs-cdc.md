# ADR 0008 — Outbox relay: polling (not CDC/Debezium)

- Status: Accepted
- Date: 2026-12-09

## Context

ADR 0003 decided on the transactional outbox. The remaining question is
how outbox rows reach Kafka: poll the table, or capture changes from the
Postgres WAL with Debezium (CDC).

## Decision

**Polling relay** (`OutboxPublisher`, every 1 s):
`SELECT … WHERE published_at IS NULL ORDER BY created_at LIMIT 100
FOR UPDATE SKIP LOCKED`, publish, mark published. `SKIP LOCKED` lets
multiple relay instances cooperate without a leader election.

## Alternatives considered

- **Debezium / CDC:** lower latency and no polling load, and the right
  answer at high volume. Rejected for v0.1: it adds a Kafka Connect
  cluster, WAL configuration, and connector state to operate, and the
  outbox table is itself the audit trail — with CDC the table becomes
  write-only and its "published?" state is invisible. Deferred, not
  dismissed; the outbox table is CDC-compatible if the project grows.
- **Publish inside the request (dual write):** rejected in ADR 0003 —
  not atomic with the DB commit.
- **Kafka transactions spanning DB + broker:** rejected in ADR 0003.

## Consequences

- Good: no extra infrastructure; publish lag is a visible, queryable
  number (`published_at - created_at`); at-least-once + idempotent
  consumers absorb the relay's failure modes.
- Bad: up to ~1 s added latency per event; polling load grows with
  throughput. Mitigation: batch size and poll interval are
  configuration (`ledgerflow.outbox.poll-ms`).
