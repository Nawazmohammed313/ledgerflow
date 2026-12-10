# Load-testing notes

## Status: no benchmark has been run yet

No latency or throughput numbers are claimed for this codebase. The
`p99` value in the API and dashboard is `null` ("Not measured") until a
run is recorded in `docs/load-test-results.md`. Do not quote any p99,
throughput, or "2.3M events/day" figure as a result of this project —
2.3M events/day is the **design scenario** for the load test below, not
measured traffic and not production traffic.

## Method (reproducible)

Tool: k6, script `scripts/load-test.js`. Run against a local
`docker compose up` stack:

```bash
docker compose up -d
k6 run scripts/load-test.js
# or: BASE_URL=http://localhost:8080 k6 run scripts/load-test.js
```

Scenario (50 VUs sustained, 7 minutes total):

1. **Metering ingest** (60%): `POST /api/v1/metering/events`, unique
   `eventId` per iteration, 10 `api_calls` per event.
2. **Subscription reads** (15%): `GET /api/v1/subscriptions` with
   `X-Tenant-Id: demo-tenant`.
3. **Subscription cursor-page walk** (15%): `GET
   /api/v1/subscriptions/page?limit=50`, following the returned
   `nextCursor` until it is null, then restarting. This is the hot
   read path under load; the plain list endpoint is not the one to
   optimise for.
4. **Dashboard summary** (10%): `GET /api/v1/dashboard/summary`.

Thresholds in the script are **targets, not results**: p99 < 300 ms,
error rate < 1%.

The script also checks readiness before the run (polls
`/actuator/health/readiness`) and, when `JWT_TOKEN` is set, sends it
as a Bearer token; without one it warns and the authenticated
endpoints return 401 visibly rather than failing silently.

## What to measure and record

- p50 / p95 / p99 per endpoint; error rate; Kafka consumer lag on
  `metering.usage`; Postgres active connections; Redis idempotency hit rate.
- Hardware the run was made on (CPU, RAM, disk, OS), the exact commit,
  and the k6 version — all of which belong in `docs/load-test-results.md`
  next to the numbers.
- Failure mode to watch: outbox relay lag under ingest spikes — if
  `published_at` lags `created_at` by > 5 s, the relay poll interval or
  batch size is the bottleneck, not the API.

## Known limits (v0.1)

- Single Postgres instance; no read replicas. The ledger hash-chain
  verification is a batch job and is not load-tested as a request path.
- The k6 script runs against the demo seed data; results do not
  generalise to other data shapes or hardware.
