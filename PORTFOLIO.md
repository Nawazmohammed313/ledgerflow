# Portfolio — three original billing-platform projects

**Flagship: LedgerFlow (this repo).** Three original projects, written
from scratch, that together cover a billing platform end to end. None
is a fork; none contains copied code; all demo data is synthetic.

> Status note: these projects live in local workspaces
> (`ledgerflow`, `meterflow`, `centledger` — sibling directories) and
> have not been published to GitHub yet. Links below are to the local
> sibling directories, not to live repositories.

## The set

| Project | What it is | The hard problem it shows |
|---|---|---|
| **ledgerflow** (this repo) | Event-driven subscription billing + payment reconciliation | Never lose a cent: outbox, idempotency, double-entry hash-chained ledger, two-phase matching |
| **meterflow** (`../meterflow`) | Real-time usage metering and event ingestion | High-volume, exactly-once counting: idempotent ingestion (REST + Kafka), windowed aggregation, entitlements and prepaid credits |
| **centledger** (`../centledger`) | Multi-tenant SaaS billing ledger with Stripe (test mode) + Python invoice parsing | The system of record: tenant isolation with Postgres RLS, idempotent Stripe webhooks, invoice parsing |

## How they fit together

```
                 ┌──────────── meterflow ────────────┐
                 │ usage events → aggregation →      │
                 │ billable metrics, entitlements    │
                 └──────────────┬────────────────────┘
                                │ billable usage
                 ┌──────────────▼────────────────────┐
                 │            ledgerflow             │
                 │ subscriptions → invoices → ledger │
                 │ → reconciliation vs bank feeds    │
                 └──────────────┬────────────────────┘
                                │ ledger as system of record
                 ┌──────────────▼────────────────────┐
                 │            centledger             │
                 │ multi-tenant ledger, Stripe       │
                 │ webhooks, invoice parsing         │
                 └───────────────────────────────────┘
```

Metering produces the usage that billing prices. Billing produces the
invoices and ledger postings that reconciliation matches against money
received. The SaaS ledger is the multi-tenant system of record that
holds it all together, with Stripe as the payment provider.

## The narrative — 9+ years, Goldman Sachs billing background

Chris is a Senior Software Engineer with 9+ years, including Goldman
Sachs, working on event-driven billing and subscription systems:
high-volume transaction processing, reconciliation and audit trails,
and real-time dashboards. These three projects are that experience
distilled into code a reviewer can read and run:

- **Event-driven design at scale** — Kafka, transactional outbox,
  idempotent consumers, DLQ (ledgerflow, meterflow).
- **Money correctness** — integer cents, balanced double-entry,
  hash-chained audit trails (ledgerflow, centledger).
- **Matching money to invoices** — two-phase reconciliation with an
  exceptions queue, and Stripe webhook dedup (ledgerflow, centledger).
- **Metering** — the usage pipeline that makes usage-based billing
  possible (meterflow).
- **Authentication & authorisation** — OAuth2/JWT resource server,
  RBAC, rotating refresh tokens, TOTP MFA, audit log (ledgerflow,
  meterflow, centledger; demo issuer only — see each repo's
  `SECURITY.md`).

Each repo states its own limits honestly (what is measured, what is a
target, what is not yet implemented) — see `REVIEW.md` in this repo
for how to review ledgerflow, and the equivalent notes in the siblings.

## Reading order

1. Start with **ledgerflow** — the flagship, and the broadest slice
   (billing, ledger, reconciliation, metering ingestion, dashboard).
2. Then **meterflow** for depth on the ingestion/aggregation path.
3. Then **centledger** for multi-tenancy, Stripe, and the ledger as a
   SaaS system of record.
