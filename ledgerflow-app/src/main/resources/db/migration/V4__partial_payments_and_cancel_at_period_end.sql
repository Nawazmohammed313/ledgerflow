-- LedgerFlow V4 — partial payments and cancel-at-period-end (edge cases, Dec 2026).
-- New entity columns added with the edge-case work; ddl-auto is
-- validate, so the columns must exist here or the app fails startup.
-- amount_paid_cents tracks cumulative partial payments on an invoice
-- (see Invoice.recordPayment); cancel_at_period_end is the flag set by
-- cancel-at-period-end (see Subscription.scheduleCancellationAtPeriodEnd).
ALTER TABLE invoices ADD COLUMN IF NOT EXISTS amount_paid_cents BIGINT NOT NULL DEFAULT 0;
ALTER TABLE invoices ADD CONSTRAINT IF NOT EXISTS chk_invoices_paid_nonnegative
    CHECK (amount_paid_cents >= 0);
ALTER TABLE subscriptions ADD COLUMN IF NOT EXISTS cancel_at_period_end BOOLEAN NOT NULL DEFAULT FALSE;
