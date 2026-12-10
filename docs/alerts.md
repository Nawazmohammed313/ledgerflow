# Alerts (LedgerFlow)

Rules: `observability/alert-rules.yml` (loaded by Prometheus via
`rule_files`). Notifications need an Alertmanager — not bundled in
the local stack — so these rules evaluate and show in the Prometheus
UI; each one names the runbook section that fixes it. Dashboards:
`observability/grafana-dashboard.json` (overview) and
`observability/grafana-scalability-dashboard.json` (this pass).

| Alert | Condition | Severity | Runbook |
|---|---|---|---|
| `LedgerflowAppDown` | `up{job="ledgerflow-app"} == 0` for 1m | critical | `docs/runbooks.md` |
| `LedgerflowOutboxLagHigh` | `ledgerflow_outbox_unpublished > 100` for 5m | warning | Runbook §2 (outbox relay lag) |
| `LedgerflowOutboxOldestHigh` | `ledgerflow_outbox_oldest_unpublished_age_seconds > 300` for 5m | warning | Runbook §2 |
| `LedgerflowErrorRateHigh` | 5xx rate > 1% for 5m | warning | `docs/runbooks.md` |
| `LedgerflowP99High` | p99 > 300 ms for 10m | warning | `docs/scalability.md` |
| `LedgerflowDlqReceiving` | `increase(ledgerflow_dlq_received_total[15m]) > 0` | warning | Runbook §1 (DLQ) |

## What is deliberately not alerted on

- **Kafka consumer lag:** the app does not export a lag metric, so
  there is no rule for it. Lag is checked with
  `kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --group ledgerflow-metering`.
  Adding a lag exporter (or a consumer-lag gauge) is the honest next
  step; a rule on a guessed metric name would never fire.
- **Outbox lag below the thresholds:** 100 rows / 5 minutes is the
  paging line. A relay that is merely behind (a burst) drains on its
  own; paging on any lag would page on every burst.

## Tuning guidance

Thresholds are starting points for the local stack, not SLAs. After
the first real load run (`docs/load-test-results.md`), set the p99
and error-rate thresholds from measured baselines, and set the
outbox thresholds from the measured drain rate under burst load.
