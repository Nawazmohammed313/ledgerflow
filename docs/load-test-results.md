# Load-test results

## Status: NOT RUN YET

No load test has been executed against this codebase. This file exists so
that the first real run has a place to land — with its method and hardware
attached to the numbers, so nobody has to take a figure on trust.

| Run | Date | Commit | Hardware | k6 | p50 | p95 | p99 | Error rate | Notes |
|-----|------|--------|----------|----|-----|-----|-----|------------|-------|
| — | — | — | — | — | — | — | — | — | No run yet. |

## How to run and record a result

1. `docker compose up -d` (starts Postgres, Kafka, Redis, the app,
   Prometheus, Grafana).
2. Seed demo data: `scripts/seed-demo-data.sql` (see README).
3. `k6 run scripts/load-test.js` — the script is the method; do not
   hand-roll a different load shape and compare the numbers.
4. Copy the k6 summary (p50/p95/p99 per endpoint, error rate) into the
   table above, plus:
   - hardware: CPU model/cores, RAM, disk type, OS, and whether the
     run was on a laptop, a VM, or CI;
   - the exact git commit and the k6 version;
   - anything anomalous (outbox lag, consumer lag, GC pauses).

## Targets (not results)

- p99 < 300 ms per endpoint under the 50-VU sustained scenario.
- Error rate < 1%.
- Design scenario: 2.3M usage events/day (~27/sec sustained, ~150/sec
  peak) for the metering path. This is a scenario size chosen for the
  test, not a measured or production figure.

## Environment where "not run yet" was established

The project was built in a Linux VM with 1.5 shared CPUs and 6 GiB RAM,
with no Java, Maven, or Docker available in that environment — so no
compile, no test run, and no load test could be executed there. That is
why this file is empty, not because the test was skipped casually.
