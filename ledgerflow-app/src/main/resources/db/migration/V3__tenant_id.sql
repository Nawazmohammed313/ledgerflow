-- LedgerFlow V3 — tenant discriminator on subscriptions (ADR 0006).
-- Shared-schema multi-tenancy, first step: subscription reads/writes are
-- tenant-scoped. Existing demo rows belong to the demo tenant.
ALTER TABLE subscriptions ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64) NOT NULL DEFAULT 'demo-tenant';
CREATE INDEX IF NOT EXISTS idx_subscriptions_tenant ON subscriptions(tenant_id);
