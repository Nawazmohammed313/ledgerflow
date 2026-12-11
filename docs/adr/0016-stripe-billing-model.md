# ADR 0016 — Stripe Billing model: Product → Price → Subscription, dunning, proration

- Status: Accepted
- Date: 2026-12-11

## Context

The original model had one table, `plans`, carrying both the product name and its price
(`amount_cents`, `billing_period`), and a subscription state machine with four states
(TRIALING, ACTIVE, PAST_DUE, CANCELLED). That conflates three things Stripe's Billing API
keeps separate — what is sold, what it costs, and the lifecycle of the sale — and it cannot
express the states a failed renewal actually produces (an unpaid subscription is not a
cancelled one, and a paused subscription is not past due).

Stripe publishes the model in its Billing docs ("How subscriptions work", "How the Billing
APIs work" — see `docs/real-world-model.md`): Product → Price → Customer → Subscription →
Invoice → PaymentIntent, with a subscription lifecycle of `trialing → active`, failed first
payment `incomplete` (23-hour window, then `incomplete_expired`), failed renewal `past_due`,
and after retries `canceled` / `unpaid` / remain `past_due` / `paused` per settings; and
Smart Retries (up to 8 retries within 2 weeks, no retry on hard declines).

## Decision

- **Catalog:** new `products` and `prices` tables (`Product`, `Price` in billing-core). A
  Price is the billable unit — amount in integer cents, currency, interval — and a
  Subscription points at a Price (`price_id`), resolved from the plan's `default_price_id` at
  creation. A price change is a new Price row, never an edit of an amount an existing
  subscription was sold at. `plans` stays as the human-facing plan identifier for backward
  compatibility with existing seed data and tests.
- **Subscription states:** INCOMPLETE, INCOMPLETE_EXPIRED, UNPAID and PAUSED added to
  `SubscriptionStatus`, with the transitions in the enum (the single source of truth, as
  before). INCOMPLETE_EXPIRED and CANCELLED are terminal. UNPAID still generates draft
  invoices but makes no payment attempts; PAUSED makes no charges while paused.
- **Dunning:** `DunningPolicy` (pure, unit-tested) + `DunningSettings` (max 8 attempts, 14-day
  window, fixed retry schedule, configurable terminal outcome defaulting to MARK_UNPAID).
  Rules, in order: hard decline → exhausted immediately (no retry, ever); attempts exhausted
  → terminal outcome; next retry outside the window → terminal outcome; otherwise retry at
  `now + delay`. The retry *times* are a fixed schedule here — Stripe chooses them with a
  model (device signals, best local time), which a portfolio project cannot reproduce, and
  claiming otherwise would be invented.
- **Proration:** `ProrationBehavior` (IMMEDIATE / NEXT_CYCLE) on plan change. IMMEDIATE keeps
  the existing cent-exact maths (credit unused old-plan time, charge prorated new-plan time).
  NEXT_CYCLE moves no money and records `pending_plan_code` for the renewal to apply.
- **Wiring:** a failed charge (`PaymentService` Post-RPC) records a failed payment on the
  subscription with the classifier's retryable flag, so dunning is driven by real charge
  outcomes; a successful payment clears dunning state and restores ACTIVE. Both lookups are
  by subscription id alone — invoices are not tenant-partitioned yet (ADR 0006), so the charge
  path has no tenant; this is the same documented gap, not a new one.

## Alternatives considered

- **Keep `plans` as the only catalog:** less code, but a plan cannot then be sold at two
  prices (monthly/annual) without duplicating the plan, and a price edit rewrites history.
  Rejected.
- **Copy Stripe's state machine exactly, including the 23-hour incomplete window:** the
  window needs a scheduler to expire INCOMPLETE subscriptions. The state exists and the
  transition exists; the expiry job does not. The gap is stated here rather than faking the
  timer.
- **ML-chosen retry times:** not reproducible honestly; fixed schedule instead, documented
  as a deliberate simplification.

## Consequences

- Good: subscriptions now express the real failure states, and dunning is bounded and
  classified instead of ad-hoc.
- Good: the catalog is append-only in spirit — prices are never edited in place.
- Bad: two catalog concepts (`plans` and `products`/`prices`) coexist during the transition;
  `plans` is legacy-compatible, not deleted, and a future cleanup should retire it or fold it
  into products.
- Bad: NEXT_CYCLE changes are recorded intent, not applied changes — the renewal job that
  applies `pending_plan_code` does not exist yet, and neither does the INCOMPLETE expiry job
  or a renewal scheduler. All three are roadmap items, listed in `docs/roadmap.md` and in
  `docs/real-world-model.md`.
