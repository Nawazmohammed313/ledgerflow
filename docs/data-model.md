# Data model

PostgreSQL, one database, Flyway migrations in
`ledgerflow-app/src/main/resources/db/migration/`. Money is integer cents
everywhere; see ADR 0002.

## Tables

```
products
  id            PK, e.g. prod_pro
  name          e.g. Pro
  description

prices
  id            PK, e.g. price_pro_monthly
  product_id    FK -> products.id
  amount_cents  BIGINT >= 0        -- price per billing period
  currency      CHAR(3), e.g. USD
  billing_interval  MONTHLY | ANNUAL

plans
  code            PK, e.g. PRO_MONTHLY
  name            e.g. Pro
  amount_cents    BIGINT >= 0        -- price per billing period
  currency        CHAR(3), e.g. USD
  billing_period  MONTHLY | ANNUAL
  default_price_id  FK -> prices.id (nullable; pre-catalog rows)

subscriptions
  id                    PK, sub_…
  customer_id           e.g. cust_demo_001
  tenant_id             e.g. demo-tenant (ADR 0006, V3)
  plan_code             FK -> plans.code
  price_id              FK -> prices.id (nullable; ADR 0016, V6)
  pending_plan_code     nullable — NEXT_CYCLE change (ADR 0016, V6)
  status                TRIALING | INCOMPLETE | INCOMPLETE_EXPIRED | ACTIVE | PAST_DUE | UNPAID | PAUSED | CANCELLED
  quantity              INT >= 1
  current_period_start  DATE
  current_period_end    DATE
  failed_payment_attempts  INT >= 0 (dunning, V6)
  next_retry_at         nullable TIMESTAMPTZ (dunning, V6)
  version               optimistic-locking counter

payment_intents (ADR 0015, V6)
  id               PK, pi_…
  invoice_id       FK -> invoices.id
  subscription_id
  amount_cents     BIGINT > 0
  currency         CHAR(3)
  status           REQUIRES_PAYMENT_METHOD | REQUIRES_CONFIRMATION | REQUIRES_ACTION | PROCESSING | SUCCEEDED | CANCELED
  idempotency_key  the charge's key (provider-side dedup)
  provider_reference  PSP charge id, once known
  failure_code     nullable decline code
  failure_kind     nullable RETRYABLE | NON_RETRYABLE

invoices
  id               PK, inv_…
  subscription_id  FK -> subscriptions.id
  status           DRAFT | OPEN | PAID | VOID
  amount_cents     BIGINT >= 0
  currency         CHAR(3)
  due_date         DATE

ledger_entries  (append-only, never UPDATE/DELETE)
  id             PK, le_…
  reference      e.g. invoice id
  previous_hash  SHA-256 of previous entry (GENESIS for the first)
  entry_hash     SHA-256(previous_hash || canonical entry) — unique
  ledger_entry_lines (entry_id FK)
    account       ACCOUNTS_RECEIVABLE | SUBSCRIPTION_REVENUE | CASH | …
    debit_cents   BIGINT >= 0
    credit_cents  BIGINT >= 0

bank_transactions
  id                  PK, e.g. txn_demo_001
  reference           bank-provided; may be truncated
  amount_cents        BIGINT
  currency            CHAR(3)
  value_date          DATE
  payee_name
  status              PENDING | MATCHED | EXCEPTION
  matched_invoice_id  nullable
  match_score         nullable, 0.0–1.0

usage_events
  event_id         PK — deduplication key
  subscription_id
  metric           e.g. api_calls
  quantity         BIGINT >= 0
  occurred_at

outbox_events (ADR 0003)
  id, topic, event_id (unique), aggregate_id, event_type, payload,
  created_at, published_at (null until the relay publishes)

idempotency_keys (ADR 0004, sharded master ADR 0017, V6)
  scope, idempotency_key — UNIQUE(scope, key)
  shard_key — floorMod(SHA-256(scope:key), 16); lookup is (scope, shard_key, key)
  state — IN_PROGRESS (reserved by Pre-RPC) | COMPLETED (response stored)
  request_fingerprint (SHA-256 of method + path + body),
  response_body, response_status

processed_events
  event_id PK, processed_at

## Relationships

```
products 1──* prices 1──* subscriptions 1──* invoices
plans 1──* subscriptions 1──* invoices
subscriptions 1──* usage_events
subscriptions 1──* payment_intents (via subscription_id)
invoices 1──* payment_intents (via invoice_id)
invoices 1──0..1 bank_transactions (via matched_invoice_id)
invoices 1──* ledger_entries (via reference)
```

## Invariants enforced where

| Invariant | Enforced by |
|---|---|
| Debits == credits | `LedgerService.post()` pre-commit check + `UnbalancedPostingException` |
| Ledger append-only | No UPDATE/DELETE code paths; hash chain verified by `verifyChain()` |
| Money is integer cents | `Money` record (`long`); DB `BIGINT` columns |
| Event dedup | `usage_events.event_id` PK; `processed_events` PK; outbox `event_id` unique |
| Idempotency replay safety | `idempotency_keys` unique (scope, key) + shard routing + IN_PROGRESS/COMPLETED lifecycle |
| Payment state machine | `PaymentIntentStatus` enum (no terminal FAILED) |
| Subscription lifecycle incl. dunning | `SubscriptionStatus` enum + `DunningPolicy` (≤ 8 retries / 14 days, no retry on hard declines) |
| Tenant scoping (subscriptions) | `TenantFilter` + `SubscriptionService.listForTenant()` |
