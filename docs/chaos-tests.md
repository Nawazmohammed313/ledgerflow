# Chaos tests (LedgerFlow)

Script: `scripts/chaos-test.sh [all|kafka|redis|postgres]`.
Local docker compose stack only — never run against a shared
environment. The script stops a dependency, asserts the documented
behaviour, then restores the stack (a `trap` restores on exit, even
on failure). Authenticated scenarios need a demo token:
`JWT_TOKEN=<token> ./scripts/chaos-test.sh` (see
`scripts/demo-curls.sh`); without one they skip the authenticated
assertions and say so, rather than passing vacuously.

## Scenarios

### 1. Kafka down mid-publish

- Stop `kafka`. Subscription create must still succeed (synchronous
  Postgres write + outbox stage; no direct Kafka call on the path)
  and the event must wait in the outbox.
- Restart `kafka`. The outbox must drain to 0 unpublished rows.
- Proves: the outbox is the durability boundary (ADR-0003/0014).

### 2. Redis down (fail open for caches)

- Stop `redis`. The dashboard summary must still return 200 by
  computing directly; idempotency must fall back to Postgres.
- Restart `redis`. Stack recovers with no action.
- Proves: Redis is a cache, never a source of truth.

### 3. Postgres down (fail closed)

- Stop `postgres`. Readiness (`/actuator/health/readiness`) must
  report DOWN — the pod leaves rotation — and no partial write may
  occur (all writes are single-transaction).
- Restart `postgres`. The app recovers; the outbox drains.
- Proves: fail-closed money handling and readiness semantics.

## Not automated (manual, documented)

- **Kill the consumer mid-batch:** stop the app while a metering
  burst is in flight, restart it, and confirm the usage totals are
  unchanged (redelivery + `eventId` dedup). The steps are in
  `docs/runbooks.md` §1; automating the timing reliably in bash
  would be flaky, so it stays a manual rehearsal.
- **Kill Kafka mid-publish at the exact send boundary:** the relay
  publishes with `.get(10s)`; a crash between broker ack and marking
  the row published is a redelivery, which consumers deduplicate.
  This is covered by the outbox-drain assertion above, not by
  timing a kill to the millisecond.

## Status

Not yet run in this environment (no Docker here to run the stack).
The script is written and syntax-checked (`bash -n`); the first run
and its results belong in `docs/load-test-results.md` next to the
load-test numbers, with the date and hardware recorded.
