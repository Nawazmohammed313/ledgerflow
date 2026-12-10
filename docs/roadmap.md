# Roadmap (LedgerFlow)

## Next: the queued ledger-agent (not built here)

A fourth project, **ledger-agent**, is queued after ledgerflow,
meterflow, and centledger are live: an AI agent for billing
operations (natural-language ledger queries, anomaly detection, a
reconciliation assistant with human review, RAG, tool-calling, audit
trail). It is **not built in this repo**. Its boundary is ADR-0012,
and the events it will consume are the ones this service already
publishes:

- `billing.events` (subscription lifecycle) and `ledger.postings`
  (balanced postings) via the transactional outbox — the agent reads
  from Kafka, it never writes to the ledger directly.
- `metering.usage` for usage questions.
- Every event carries `eventId` and `correlationId`; the agent must
  deduplicate on `eventId` like any other consumer, and any action
  it proposes that moves money goes through human review (the audit
  trail requirement in ADR-0012).

The same standards apply to it as to the first three projects
(clean code, feature-branch → PR → main, no hiring-manager framing
in docs, real-world authn/authz, security, edge cases, scalable /
reliable / observable / event-driven, no backdating, All Rights
Reserved). Deployment is local-only, like the first three:
docker-compose + Kubernetes manifests in `k8s/`; no cloud
deployment, no container-registry push, no live demo URL.

## After that (this service)

- HPA on outbox lag (Prometheus adapter for custom metrics).
- Kafka consumer-lag metric export + alert.
- Read replicas for dashboard/analytics reads.
- Multi-broker Kafka (replication factor 3, `min.insync.replicas=2`).
- A real Alertmanager + notification routing for the alert rules.
