# ADR 0003 — Transactional outbox for reliable event publication

- Status: Accepted
- Date: 2026-12-09

## Context

Publishing to Kafka inside a database transaction is not atomic: the DB can
commit while the publish fails (event lost) or the publish can succeed while
the DB rolls back (phantom event). Both break billing correctness.

## Decision

Write the business row and an `outbox_events` row in one Postgres transaction.
A separate relay (`OutboxPublisher`, polling with `SELECT ... FOR UPDATE SKIP
LOCKED`) publishes pending rows to Kafka and marks them published. At-least-
once delivery is accepted; consumers deduplicate on `eventId`.

## Alternatives considered

- Kafka transactions spanning DB + broker: rejected — couples the DB to
  broker availability and complicates the code for no benefit at this scale.
- Change-data-capture (Debezium): deferred — heavier to operate; the outbox
  table is simple, visible, and testable in a portfolio project.

## Consequences

- Good: no lost or phantom events; publish lag is observable (`published_at`).
- Bad: extra table + relay; at-least-once means consumers must be idempotent
  (see ADR 0004).
