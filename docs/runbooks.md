# Runbooks — incidents, DLQ, retries

## 1. Poison usage event → DLQ (`metering.usage.dlq`)

**Symptom:** a usage event fails 3 times in `MeteringEventConsumer`
(`@RetryableTopic(attempts = "3", backoff 1s ×2)`) and lands on
`metering.usage.dlq`; `onDeadLetter()` logs it.

**Do:**

1. Read the DLQ record:
   `kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic metering.usage.dlq --from-beginning`
2. Identify the cause from the log line (usually a malformed payload or
   an unknown subscription id — check `eventId`, `subscriptionId`).
3. Fix the producer or the data. Do **not** edit the DLQ record in place.
4. Replay: re-publish the corrected event to `metering.usage` with the
   **same `eventId`** — ingestion deduplicates on `eventId`, so a
   replay after a partial success cannot double-count.
5. Confirm the event appears in `usage_events` and the DLQ stops growing.

**Do not:** delete DLQ records to "clear" the problem, or replay with a
new `eventId` (that would double-count if the original was partially
applied).

## 2. Outbox relay lag

**Symptom:** `outbox_events.published_at` lags `created_at` by > 5 s.

**Do:**

1. Check the app is up and Kafka is reachable:
   `curl localhost:8080/actuator/health`, `kafka-topics.sh --bootstrap-server localhost:9092 --list`.
2. Check the relay is running: `OutboxPublisher.publishPending` runs
   every 1 s (`ledgerflow.outbox.poll-ms`).
3. If Kafka is down, do nothing to the data — outbox rows accumulate
   safely and publish when Kafka returns. The API stays up.
4. If Kafka is up but lag persists, the batch size (100) or poll
   interval is the bottleneck; raise the batch size first, then the
   poll frequency. Never bypass the outbox by publishing directly.

## 3. Reconciliation exceptions queue growing

**Symptom:** `GET /api/v1/reconciliation/exceptions` grows; match rate falls.

**Do:**

1. Open `/exceptions` in the dashboard; each row shows the bank
   reference, amount, value date and payee.
2. Common causes: truncated bank reference (Phase 1 cannot match),
   a fee deducted so the amount differs by more than the ±1 cent
   tolerance, or settlement more than ±3 days from the invoice date.
3. Resolve manually: match to the correct invoice in the ops UI (or
   via the API once a manual-match endpoint exists — roadmap), then
   mark the invoice PAID. Record the reason; do not auto-match below
   the 0.80 confidence threshold (ADR 0005).

## 4. Ledger hash-chain verification fails

**Symptom:** `GET /api/v1/ledger/verify-chain` returns `false`.

**Do:**

1. Stop and think — this means a ledger row was tampered with or a
   bug wrote a bad hash. Do **not** "fix" it by recomputing hashes.
2. Find the first bad entry by recomputing the chain in order
   (`LedgerService.verifyChain()` walks entries in creation order).
3. Restore from backup / investigate the write path. Corrections to
   the ledger are reversing entries, never edits.

## 5. Duplicate charge / subscription reported

**Symptom:** a customer was charged twice or has two subscriptions.

**Do:**

1. Check the `Idempotency-Key` the client sent and look up
   `idempotency_keys` for that scope/key — a replay with the same key
   returns the stored response, so a true duplicate means the client
   sent a *different* key (client bug) or bypassed the API.
2. Check `processed_events` for the Kafka `eventId` — a redelivery is
   a no-op.
3. Remedy with a reversing ledger entry and a subscription cancel;
   never delete the duplicate rows.

## 6. Idempotency replay with a different body → 409

Expected behaviour, not an incident: the same key with a different
request fingerprint is a client error. The client must use a new key
for a new request.

## 7. Edge cases added Dec 2026 (see EDGE_CASES.md)

## 8. DLQ replay by script (ADR-0014)

`scripts/dlq-replay.sh <eventId>` re-publishes the exact stored
payload to `metering.usage` with the original `eventId` (a new id
would double-count). It asks for confirmation before publishing,
and refuses to run without a reachable Kafka (it checks
`kafka-topics.sh --list` first). Use it after fixing the cause of
the poison event; a replay of an event that is still poisoned just
lands in the DLQ again after 3 attempts. The script is the
mechanical form of §1 above; §1 remains the authority on the
decision (when to replay, when to fix first).

## 9. Chaos / failure rehearsals (ADR-0014)

`scripts/chaos-test.sh [all|kafka|redis|postgres]` proves the
failure modes in `docs/failure-modes.md` on the local stack
(Kafka down → outbox holds events; Redis down → caches fail open;
Postgres down → readiness DOWN, fail closed). See
`docs/chaos-tests.md` for the scenarios and what is still manual.
Run it after any change to the outbox, the DLQ, or the health
indicators — a rehearsal that has never been run is not a guarantee.

- **Reconciliation exception, duplicate feed row / double payment:** the
  second row for an already-settled invoice lands in the exceptions
  queue. Check whether the first row already settled it before acting;
  never auto-match below 0.80, and never delete the duplicate row.
- **Partial payment:** the invoice stays OPEN with `amountPaidCents`
  recorded. Do not void it (void is rejected while paid > 0); refund
  via a ledger reversal (`postReversal`, reference `<original>:reversal`),
  then void. Before refunding, check no `:reversal` posting exists —
  two reversals double-refund.
- **Malformed Kafka billing event:** logged as an error and skipped
  (no invoice, no DLQ — the listener acknowledges it). Fix the producer
  and re-publish with a new eventId.
- **Zero-amount invoice:** issued like any other and settled with
  `markPaid()`; a $0 payment is rejected, so the two paths cannot be
  confused.
