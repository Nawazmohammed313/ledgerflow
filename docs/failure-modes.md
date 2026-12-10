# Failure modes (LedgerFlow)

What happens when each dependency fails. "Fail open" means the
service keeps serving; "fail closed" means it refuses rather than
risk a wrong answer. Detection and recovery are per row; the chaos
script (`scripts/chaos-test.sh`) proves rows 1–3 on the local stack.

| Dependency | Failure | Behaviour | Detection | Recovery |
|---|---|---|---|---|
| Kafka down | Broker unreachable | **Fail safe:** API stays up; subscription/ledger writes still commit; events wait in the outbox (durable in Postgres) | Outbox unpublished gauge + oldest-age gauge; `OutboxHealthIndicator` DOWN after 10 min / 1,000 rows; alert `LedgerflowOutboxLagHigh` | Restart Kafka; relay drains automatically; no action on the data |
| Kafka down | Publish fails mid-batch | **Fail safe:** row stays unpublished, `attempts`+1, `last_error` recorded; relay retries next poll; breaker opens after 5 failures and fails fast | `ledgerflow.outbox.failed` counter; relay logs | Automatic on broker return |
| Kafka consumer killed mid-batch | Pod dies after processing, before ack | **Safe:** record re-delivers on restart; `eventId` dedup makes it a no-op | Consumer lag via `kafka-consumer-groups.sh` | Automatic |
| Kafka poison event | Malformed payload / unknown subscription | **Fail safe:** 3 attempts, then `metering.usage.dlq`; partition never stalls | `ledgerflow.dlq.received` counter; alert `LedgerflowDlqReceiving` | Fix cause, replay with `scripts/dlq-replay.sh <eventId>` (same id) |
| Redis down | Cache unreachable | **Fail open (reads):** dashboard summary computes directly; idempotency falls back to Postgres records | Cache-failure warn logs | Automatic on Redis return |
| Redis down | Rate limiting (metering service) | **Fail open:** ingestion continues; limit unenforced while Redis is down | Warn logs | Automatic |
| Postgres down | DB unreachable | **Fail closed:** readiness DOWN, pod leaves rotation; writes fail with 5xx; nothing half-written (single-tx writes) | Readiness probe; alert `LedgerflowAppDown` (if the whole app is down) | Restart Postgres; app recovers; outbox drains |
| Postgres slow | Pool exhausted / slow queries | **Degrade:** Hikari leak detection logs at 30 s; requests time out at the Tomcat/Kafka timeouts rather than queueing forever | Hikari metrics, p99 alert | Scale pool/read replicas (see `docs/scalability.md`) |
| Metering service down (split shape) | HTTP 5xx / unreachable | **Fail closed for that call:** `MeteringUnavailableException` → 503; billing callers degrade (price from last confirmed total) | Breaker state, 503 rate | Automatic; breaker half-opens after 30 s |
| Downstream slow (any) | Latency spike | **Bounded:** timeouts everywhere (see `docs/reliability.md`); retries use full jitter so replicas do not retry in lockstep | p99 alert | Fix the downstream; no code change |

## What is never done

- Never delete DLQ records to "clear" a problem.
- Never replay with a new `eventId` (double-count risk).
- Never "fix" a failed hash-chain verification by recomputing hashes
  (see runbook §4); corrections are reversing entries.
- Never bypass the outbox with a direct publish.
- Never auto-match reconciliation below the 0.80 confidence threshold.
