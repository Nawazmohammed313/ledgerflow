-- LedgerFlow V6 — Stripe Billing catalog (Product → Price → Subscription), subscription
-- dunning fields, payment_intents, sharded idempotency (ADRs 0015/0016/0017/0018).
-- Money stays integer cents (BIGINT); no float anywhere.

CREATE TABLE IF NOT EXISTS products (
    id VARCHAR(64) PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    description TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS prices (
    id VARCHAR(64) PRIMARY KEY,
    product_id VARCHAR(64) NOT NULL REFERENCES products(id),
    amount_cents BIGINT NOT NULL CHECK (amount_cents >= 0),
    currency CHAR(3) NOT NULL DEFAULT 'USD',
    billing_interval VARCHAR(16) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_prices_product ON prices(product_id);

-- Seed catalog matching the demo plans (see scripts/seed-demo-data.sql).
INSERT INTO products (id, name, description, created_at) VALUES
  ('prod_starter', 'Starter', 'Starter plan', now()),
  ('prod_pro', 'Pro', 'Pro plan', now()),
  ('prod_scale', 'Scale', 'Scale plan', now())
ON CONFLICT (id) DO NOTHING;
INSERT INTO prices (id, product_id, amount_cents, currency, billing_interval, created_at) VALUES
  ('price_starter_monthly', 'prod_starter', 1999, 'USD', 'MONTHLY', now()),
  ('price_pro_monthly', 'prod_pro', 4999, 'USD', 'MONTHLY', now()),
  ('price_scale_annual', 'prod_scale', 49900, 'USD', 'ANNUAL', now())
ON CONFLICT (id) DO NOTHING;

ALTER TABLE plans ADD COLUMN IF NOT EXISTS default_price_id VARCHAR(64) REFERENCES prices(id);
UPDATE plans SET default_price_id = 'price_starter_monthly'
  WHERE code = 'STARTER_MONTHLY' AND default_price_id IS NULL;
UPDATE plans SET default_price_id = 'price_pro_monthly'
  WHERE code = 'PRO_MONTHLY' AND default_price_id IS NULL;
UPDATE plans SET default_price_id = 'price_scale_annual'
  WHERE code = 'SCALE_ANNUAL' AND default_price_id IS NULL;

ALTER TABLE subscriptions ADD COLUMN IF NOT EXISTS price_id VARCHAR(64) REFERENCES prices(id);
ALTER TABLE subscriptions ADD COLUMN IF NOT EXISTS pending_plan_code VARCHAR(64);
ALTER TABLE subscriptions ADD COLUMN IF NOT EXISTS failed_payment_attempts INT NOT NULL DEFAULT 0;
ALTER TABLE subscriptions ADD COLUMN IF NOT EXISTS next_retry_at TIMESTAMPTZ;

CREATE TABLE IF NOT EXISTS payment_intents (
    id VARCHAR(64) PRIMARY KEY,
    invoice_id VARCHAR(64) NOT NULL REFERENCES invoices(id),
    subscription_id VARCHAR(64),
    amount_cents BIGINT NOT NULL CHECK (amount_cents > 0),
    currency CHAR(3) NOT NULL DEFAULT 'USD',
    status VARCHAR(32) NOT NULL,
    idempotency_key VARCHAR(200) NOT NULL,
    provider_reference VARCHAR(128),
    failure_code VARCHAR(32),
    failure_kind VARCHAR(16),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_payment_intents_invoice ON payment_intents(invoice_id);
CREATE INDEX IF NOT EXISTS idx_payment_intents_idempotency_key ON payment_intents(idempotency_key);
CREATE INDEX IF NOT EXISTS idx_payment_intents_provider_ref ON payment_intents(provider_reference);

ALTER TABLE idempotency_keys ADD COLUMN IF NOT EXISTS shard_key INT NOT NULL DEFAULT 0;
ALTER TABLE idempotency_keys ADD COLUMN IF NOT EXISTS state VARCHAR(16) NOT NULL DEFAULT 'COMPLETED';
CREATE INDEX IF NOT EXISTS idx_idempotency_shard ON idempotency_keys(scope, shard_key);
