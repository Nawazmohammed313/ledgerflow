# ADR 0004 — Idempotency-Key on mutating APIs, stored in Redis + Postgres

- Status: Accepted
- Date: 2026-12-09

## Context

Clients retry. A retried `POST /subscriptions` or `POST /ledger/postings`
must not create a second subscription or double-post money. Network
timeouts make "did it go through?" unanswerable from the client side.

## Decision

- Every mutating endpoint accepts `Idempotency-Key`. The key is scoped to
  (tenant, endpoint, key) and stored with the request fingerprint and the
  full response.
- Fast path: Redis, TTL 24h. Durable path: Postgres `idempotency_keys` table,
  unique on the scope; a replay returns the stored response with
  `Idempotency-Replayed: true` and the original status code.
- A replay with a *different* body for the same key returns 409 Conflict.
- Consumers deduplicate on `eventId` the same way (processed-events table).

## Consequences

- Good: safe retries for clients and for the outbox relay.
- Bad: storage cost per request; keys must be treated as untrusted input
  (length-capped, no PII). Keys are not a substitute for auth.
