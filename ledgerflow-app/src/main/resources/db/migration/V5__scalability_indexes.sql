-- LedgerFlow V5 — scalability indexes + outbox relay bookkeeping (ADR-0010).
-- Every index below serves a hot path; the full list and the query each
-- serves is in docs/scalability.md. All indexes are created concurrently-safe
-- for a fresh Flyway run (CREATE INDEX IF NOT EXISTS) and none changes a
-- constraint, so the migration is safe to run against the demo seed.
-- Outbox attempts/last_error are relay bookkeeping (see OutboxEvent).

-- Tenant-scoped subscription reads + status counts (dashboard MRR, list endpoints).
CREATE INDEX IF NOT EXISTS idx_subscriptions_tenant_status
    ON subscriptions (tenant_id, status);
CREATE INDEX IF NOT EXISTS idx_subscriptions_tenant_created
    ON subscriptions (tenant_id, created_at, id);

-- Invoice list by subscription, newest first (dashboard + invoice list endpoint).
CREATE INDEX IF NOT EXISTS idx_invoices_subscription_created
    ON invoices (subscription_id, created_at DESC, id);

-- Usage lookups by subscription + metric over time (metering read path).
CREATE INDEX IF NOT EXISTS idx_usage_subscription_metric_time
    ON usage_events (subscription_id, metric, occurred_at);

-- Reconciliation: pending bank transactions by value date (exception queue, match runs).
CREATE INDEX IF NOT EXISTS idx_bank_tx_status_value_date
    ON bank_transactions (status, value_date);

-- Ledger line lookups per entry (balance computation walks lines by entry).
CREATE INDEX IF NOT EXISTS idx_ledger_lines_entry
    ON ledger_entry_lines (entry_id);

-- Outbox relay bookkeeping.
ALTER TABLE outbox_events ADD COLUMN IF NOT EXISTS attempts INT NOT NULL DEFAULT 0;
ALTER TABLE outbox_events ADD COLUMN IF NOT EXISTS last_error TEXT;
