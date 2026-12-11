-- LedgerFlow demo seed data — SYNTHETIC ONLY.
-- Invented customers, invented companies, round-number amounts. No real data.
BEGIN;

INSERT INTO plans (code, name, amount_cents, currency, billing_period, default_price_id, created_at)
VALUES
  ('STARTER_MONTHLY', 'Starter', 1999, 'USD', 'MONTHLY', 'price_starter_monthly', now()),
  ('PRO_MONTHLY',     'Pro',     4999, 'USD', 'MONTHLY', 'price_pro_monthly', now()),
  ('SCALE_ANNUAL',    'Scale',  49900, 'USD', 'ANNUAL',  'price_scale_annual', now())
ON CONFLICT (code) DO UPDATE SET default_price_id = EXCLUDED.default_price_id;

INSERT INTO subscriptions (id, customer_id, tenant_id, plan_code, status, quantity, current_period_start, current_period_end, created_at)
VALUES
  ('sub_demo_001', 'cust_demo_001', 'demo-tenant', 'PRO_MONTHLY',     'ACTIVE', 2, '2026-12-01', '2027-01-01', now()),
  ('sub_demo_002', 'cust_demo_002', 'demo-tenant', 'STARTER_MONTHLY', 'ACTIVE', 1, '2026-12-01', '2027-01-01', now()),
  ('sub_demo_003', 'cust_demo_003', 'demo-tenant', 'SCALE_ANNUAL',    'TRIALING', 1, '2026-12-01', '2027-12-01', now())
ON CONFLICT (id) DO NOTHING;

INSERT INTO invoices (id, subscription_id, status, amount_cents, currency, due_date, created_at)
VALUES
  ('inv_demo_001', 'sub_demo_001', 'OPEN', 9998, 'USD', '2026-12-15', now()),
  ('inv_demo_002', 'sub_demo_002', 'PAID', 1999, 'USD', '2026-12-01', now()),
  ('inv_demo_003', 'sub_demo_003', 'DRAFT', 49900, 'USD', '2027-01-01', now())
ON CONFLICT (id) DO NOTHING;

-- Bank transactions: one exact match (inv_demo_001), one unmatched (exception).
INSERT INTO bank_transactions (id, reference, amount_cents, currency, value_date, payee_name, status, created_at)
VALUES
  ('txn_demo_001', 'inv_demo_001', 9998, 'USD', '2026-12-02', 'Demo Acme Corp', 'PENDING', now()),
  ('txn_demo_002', 'UNKNOWN-REF-42', 2500, 'USD', '2026-12-03', 'Demo Unknown Payer', 'PENDING', now())
ON CONFLICT (id) DO NOTHING;

COMMIT;
