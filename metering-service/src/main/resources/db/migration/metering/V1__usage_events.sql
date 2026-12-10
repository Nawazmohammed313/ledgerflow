-- metering-service V1 — the service's own database (ADR 0011).
-- This is the ONLY table the metering service owns. It is a copy of
-- the usage_events table from the app's V1 migration, in the service's
-- own Flyway history and its own database (ledgerflow_metering): the
-- two histories never run against the same database, so there is no
-- shared-schema coupling between the services.
CREATE TABLE IF NOT EXISTS usage_events (
    event_id VARCHAR(128) PRIMARY KEY,
    subscription_id VARCHAR(64) NOT NULL,
    metric VARCHAR(64) NOT NULL,
    quantity BIGINT NOT NULL CHECK (quantity >= 0),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_usage_subscription ON usage_events(subscription_id, metric);
