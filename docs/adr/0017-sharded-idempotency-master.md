# ADR 0017 — Sharded idempotency master

- Status: Accepted
- Date: 2026-12-11

## Context

ADR 0004/0007 already stored idempotency keys in Redis (fast path, 24 h TTL) + Postgres
(durable guard, unique on scope + key), with a request fingerprint for same-key /
different-request detection. That design has two gaps for the payment path: it has no notion
of a request *in flight* (two concurrent twins can both pass the "not seen" check), and it
has no routing key for a future sharded deployment.

Airbnb's Orpheus post states the rule that matters here: idempotency tables are always
read/written on the **sharded master, never a replica** — replica lag alone can cause a
double charge. Adyen's accounting post makes the same point from the other side: its
accounting clusters are sharded, and the sharding key is chosen so lookups stay local.

## Decision

- `ShardedIdempotencyMaster` (`ledgerflow-app`, implements the `IdempotencyStore` port) is
  the durable store behind the Orpheus executor. Every key gets a **shard key**:
  `floorMod(first 4 bytes of SHA-256(scope + ":" + key), shardCount)`, default 16 shards
  (`ledgerflow.idempotency.shards`). The shard is stable — the same key always routes to the
  same shard — and lookups are (scope, shard, key) point lookups.
- Records have a **lifecycle**: IN_PROGRESS (reserved by Pre-RPC) → COMPLETED (response
  stored by Post-RPC). `reserve` returns NEW, REPLAY (stored response + status), or throws:
  409 on a fingerprint conflict, 409 on a *fresh* IN_PROGRESS twin (retry later, never run a
  second charge in parallel). An IN_PROGRESS record older than 10 minutes is reclaimed — its
  owner is assumed dead — so a crashed executor cannot strand a key forever.
- `complete` marks the record COMPLETED with the response body + HTTP status (including 402
  for a declined charge: Stripe replays saved responses including their status code) and
  writes the Redis fast path. `abandon` deletes the reservation, so a retry after a transient
  failure re-executes cleanly instead of replaying a failure that never happened.
- The master **never opens its own transaction**: its methods join the executor's Pre/Post-RPC
  transaction (no `@Transactional` here), so the reservation and the application's writes
  commit together. The master always uses the primary datasource — if read replicas are added
  later, this class must not be pointed at one.
- The existing HTTP `IdempotencyFilter` is unchanged (it guards the API edge, not the PSP
  path); its records now also carry the shard key, computed the same way.

## Alternatives considered

- **Keep the flat (scope, key) table for payments too:** simpler, but the payment path then
  cannot distinguish "never seen" from "in flight", and concurrent twins race. Rejected.
- **Redis-only in-flight tracking (SETNX with TTL):** fast, but a cache eviction resurrects
  duplicates — the same reason ADR 0007 rejected Redis-only. Rejected.
- **Drop the old unique constraint and replace it with (scope, shard_key, key):** the honest
  end state for a sharded deployment, but dropping a constraint by its auto-generated name is
  fragile in Flyway, and on one database the existing (scope, key) constraint is the
  equivalent backstop. Deferred: the V6 migration keeps (scope, key) unique and adds the
  shard index; the per-shard constraint is documented as the deployment-time change.

## Consequences

- Good: concurrent duplicate charges are rejected, not raced; stale reservations self-heal;
  the table is partition-ready.
- Good: the replay contract is explicit and tested (see `ShardedIdempotencyMasterTest`,
  `OrpheusPaymentExecutorTest`).
- Bad: two idempotency mechanisms now exist (filter for the HTTP edge, master for the PSP
  path) with different scopes; they are complementary, not duplicates, but the layering must
  be understood — it is documented in `docs/architecture.md`.
- Bad: all 16 shards live on one Postgres today. The sharding is a routing concept being
  built, not a multi-database deployment — claiming otherwise would be invented scale.
