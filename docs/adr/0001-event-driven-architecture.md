# ADR 0001 — Event-driven architecture with Kafka

- Status: Accepted
- Date: 2026-12-09

## Context

Billing is a set of long-lived, cross-service workflows: a subscription change
produces an invoice, which produces a ledger posting, which must be matched
against a bank transaction days later. Synchronous calls between those steps
couple availability and make retries ambiguous (did the charge happen?).

## Decision

Services communicate through Kafka topics (`billing.events`,
`ledger.postings`, `metering.usage`) instead of synchronous HTTP between
modules. State changes are first committed to Postgres together with an
outbox row in the same transaction (see ADR 0003); a relay publishes the
outbox row to Kafka. Consumers are idempotent and dead-letter on repeated
failure.

## Consequences

- Good: services evolve and scale independently; a metering spike cannot
  take down invoicing; every state change leaves an auditable event trail.
- Bad: eventual consistency — the dashboard must tolerate a lagging invoice
  status; consumers must be idempotent; debugging needs correlation ids.
- Mitigation: every event carries `correlationId`, `eventId` and
  `occurredAt`; the dashboard shows staleness explicitly.
