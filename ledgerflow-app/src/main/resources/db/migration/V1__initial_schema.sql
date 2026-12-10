-- LedgerFlow V1 — core schema. Synthetic demo data is seeded separately.
CREATE TABLE IF NOT EXISTS plans (
    code VARCHAR(64) PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    amount_cents BIGINT NOT NULL CHECK (amount_cents >= 0),
    currency CHAR(3) NOT NULL DEFAULT 'USD',
    billing_period VARCHAR(16) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS subscriptions (
    id VARCHAR(64) PRIMARY KEY,
    customer_id VARCHAR(64) NOT NULL,
    plan_code VARCHAR(64) NOT NULL REFERENCES plans(code),
    status VARCHAR(32) NOT NULL,
    quantity INT NOT NULL CHECK (quantity >= 1),
    current_period_start DATE NOT NULL,
    current_period_end DATE NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_subscriptions_customer ON subscriptions(customer_id);
CREATE TABLE IF NOT EXISTS invoices (
    id VARCHAR(64) PRIMARY KEY,
    subscription_id VARCHAR(64) NOT NULL REFERENCES subscriptions(id),
    status VARCHAR(32) NOT NULL,
    amount_cents BIGINT NOT NULL CHECK (amount_cents >= 0),
    currency CHAR(3) NOT NULL DEFAULT 'USD',
    due_date DATE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS ledger_entries (
    id VARCHAR(64) PRIMARY KEY,
    reference VARCHAR(255) NOT NULL,
    previous_hash VARCHAR(128) NOT NULL,
    entry_hash VARCHAR(128) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS ledger_entry_lines (
    entry_id VARCHAR(64) NOT NULL REFERENCES ledger_entries(id),
    account VARCHAR(64) NOT NULL,
    debit_cents BIGINT NOT NULL CHECK (debit_cents >= 0),
    credit_cents BIGINT NOT NULL CHECK (credit_cents >= 0)
);
CREATE TABLE IF NOT EXISTS bank_transactions (
    id VARCHAR(64) PRIMARY KEY,
    reference VARCHAR(255) NOT NULL,
    amount_cents BIGINT NOT NULL,
    currency CHAR(3) NOT NULL DEFAULT 'USD',
    value_date DATE NOT NULL,
    payee_name VARCHAR(255),
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    matched_invoice_id VARCHAR(64),
    match_score DOUBLE PRECISION,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS usage_events (
    event_id VARCHAR(128) PRIMARY KEY,
    subscription_id VARCHAR(64) NOT NULL,
    metric VARCHAR(64) NOT NULL,
    quantity BIGINT NOT NULL CHECK (quantity >= 0),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_usage_subscription ON usage_events(subscription_id, metric);
