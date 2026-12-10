# Observability

## What is wired up

- **Spring Boot Actuator:** `health`, `info`, `metrics`, `prometheus`
  are exposed (`application.yml`). `GET /actuator/health` is the
  readiness signal used in the demo.
- **Prometheus:** `observability/prometheus.yml` scrapes
  `app:8080/actuator/prometheus` every 15 s. Started by
  `docker compose up` on <http://localhost:9090>.
- **Grafana:** started by `docker compose up` on
  <http://localhost:3001> (local demo login `admin` / `admin` — change
  it; see `docs/security.md`). Import
  `observability/grafana-dashboard.json`: panels for HTTP request
  rate, HTTP p99 latency (target line 0.300 s), and JVM heap used.
  The dashboard JSON describes its panels in its `description` field.

## What is NOT wired up (stated, not faked)

- **Kafka consumer lag** has no Grafana panel: the app does not export
  a lag metric. Check lag with
  `kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --group ledgerflow-metering`
  (see `docs/runbooks.md`).
- **No screenshot is bundled:** no benchmark or long run has been
  executed, so there is no real Grafana screenshot to show. The
  dashboard layout is described in the JSON and in the README's
  dashboard mock; a screenshot belongs here after the first real run.
- **No Alertmanager in the local stack:** alert rules
  (`observability/alert-rules.yml`) evaluate and show in Prometheus;
  notifications need an Alertmanager wired up later.

## What changed in Dec 2026 (ADR-0014)

- **Structured logging:** `logback-spring.xml` — logfmt with
  `correlationId`, `traceId`, `spanId`; `CorrelationIdFilter`
  generates/propagates `X-Correlation-Id` on every HTTP request and
  the outbox relay stamps it onto every Kafka header.
- **Metrics:** `LedgerflowMetrics` — outbox published/failed counters,
  unpublished-row and oldest-age gauges, DLQ counter. The Prometheus
  registry was missing from the app pom and is now present, so
  `/actuator/prometheus` works.
- **Distributed tracing:** micrometer-tracing-bridge-otel + OTLP
  exporter; Jaeger all-in-one in `docker-compose.yml`. Sampling 1.0
  locally, 0.1 in the k8s ConfigMap.
- **Health/readiness:** liveness + readiness probes, plus
  `OutboxHealthIndicator` (DOWN when the oldest unpublished row is
  older than 10 minutes or 1,000 rows are unpublished).
- **Scalability dashboard:**
  `observability/grafana-scalability-dashboard.json` (9 panels:
  outbox lag, DLQ, HTTP p99, errors, pool, consumer).
- **Alerts:** `observability/alert-rules.yml` (6 rules; see
  `docs/alerts.md`).

## Key metrics to watch

| Signal | Source | Why |
|---|---|---|
| `http_server_requests_seconds` p99 | Prometheus / Grafana | Latency vs the 300 ms target |
| Outbox unpublished-row age | `outbox_events` query | Relay lag — see runbook §2 |
| `metering.usage.dlq` depth | Kafka | Poison events — see runbook §1 |
| Exceptions queue size | `GET /api/v1/reconciliation/exceptions` | Recon health |
| Hash-chain verification | `GET /api/v1/ledger/verify-chain` | Ledger integrity |
