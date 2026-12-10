# ADR 0007 — Idempotency: Redis fast path + Postgres durable record

- Status: Accepted
- Date: 2026-12-09

## Context

Idempotency (ADR 0004) needs a store that is fast on the replay path and
durable enough that a cache flush does not resurrect duplicates. One
store cannot do both well.

## Decision

Two stores, one contract:

- **Redis** is the fast path: `idem:<scope>:<key>` → stored response,
  24 h TTL. A replay hits Redis and never touches Postgres.
- **Postgres `idempotency_keys`** is the durable guard: `UNIQUE(scope,
  key)` means a concurrent duplicate insert fails at the database even
  if Redis is empty or down. The request fingerprint (SHA-256 of method
  + path + body) is stored alongside, so a same-key/different-body
  replay is detected and answered 409.

## Alternatives considered

- **Postgres only:** correct, but every replay is a DB read on the hot
  path; rejected for latency, not correctness.
- **Redis only:** fast, but a cache eviction or failover silently
  re-allows a duplicate charge — unacceptable for money. Rejected.
- **Client-generated UUIDs as the only dedup:** helps, but a client
  that retries with a fresh key (the common bug) is unprotected.

## Consequences

- Good: replays are fast and safe; the DB constraint is the backstop.
- Bad: two stores to operate; a Redis outage degrades replay latency
  to the Postgres path (still correct). Keys are capped at 200 chars
  and treated as untrusted input.
