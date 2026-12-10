# ADR 0006 — Shared Postgres, modular monolith (not database-per-service) — and tenant scoping

- Status: Accepted
- Date: 2026-12-09

## Context

The six Maven modules (billing-core, ledger, invoicing, reconciliation,
metering, app) could each own a database, or share one. A database per
service is the textbook microservices answer; it is also the most
operationally expensive answer for a portfolio project with no traffic.

## Decision

- **One Postgres database, shared by all modules** (modular monolith).
  Module boundaries are enforced in code (packages, separate jars), not
  by database boundaries. Cross-module reads use repositories, not SQL
  across tables owned by another module — the discipline is a code-review
  rule, and Flyway migrations are owned per module area.
- **Tenant scoping (first step):** shared-schema multi-tenancy with a
  `tenant_id` discriminator. `subscriptions.tenant_id` exists (V3);
  `TenantFilter` resolves the tenant from `X-Tenant-Id`, and subscription
  reads/writes are tenant-scoped. Ledger, invoicing and reconciliation
  tables are **not yet tenant-partitioned** — they run under the demo
  tenant. That boundary is stated in `docs/security.md`, not hidden.
- **Rejected alternative — database per service:** correct at scale, but
  it would make the transactional outbox (ADR 0003) span databases and
  force distributed transactions or sagas for the subscription →
  invoice → ledger flow, which is exactly the flow this project wants
  to keep atomic. Deferred until a module genuinely needs independent
  scaling or a different store.
- **Rejected alternative — Postgres row-level security (RLS) now:**
  RLS is the right enforcement for multi-tenancy at scale (the sibling
  project centledger uses it), but it needs per-tenant DB roles and a
  connection-pool story that this demo does not have. Application-level
  scoping first, RLS as the roadmap hardening step.

## Consequences

- Good: the outbox + business row commit atomically; one `docker compose`
  stack runs the whole system; migrations are simple.
- Bad: a bug in one module can read another module's tables; tenant
  isolation is partial in v0.1. Both are documented limitations, and the
  module structure is the migration path to per-service databases.
