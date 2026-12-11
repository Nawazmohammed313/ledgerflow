# Real-world model — what this project is modelled on, and what it is not

LedgerFlow is **original code, written for this project**. Its payment and billing
architecture is *modelled on* the architectures Airbnb and Stripe have published — the
patterns, state machines and rules below — but **no code was copied from Airbnb, Stripe, or
any other company**: Airbnb's Orpheus is closed-source, Stripe's systems are closed-source,
and this codebase contains no code from either. There is **no affiliation** with Airbnb or
Stripe, and nothing here is endorsed by them. Kill Bill remains a secondary reference for
the billing domain model (see the README header); it is not the model for the payment
patterns in this document.

## Sources (the exact posts and docs)

### Airbnb — Orpheus

1. **"Avoiding double payments in a distributed payments system"**, Jon Chew & Ninad Khisti,
   Airbnb Engineering, 2019-04-16.
   https://medium.com/airbnb-engineering/avoiding-double-payments-in-a-distributed-payments-system-2981f6b070bb
   — Orpheus: a Java idempotency *library* (not a service); idempotency key per logical
   request; idempotency tables always read/written on the **sharded master** (never a
   replica); every request split into **Pre-RPC → RPC → Post-RPC** with the ground rules **no
   network calls in Pre/Post-RPC; no DB access in RPC**; each DB phase wrapped in one
   transaction opened by the library; errors classified **retryable vs non-retryable**, with
   misclassification itself a correctness bug; on retry, first do an idempotent status query.
2. **"Scaling Airbnb's Payment Platform"**, Airbnb Engineering.
   https://medium.com/airbnb-engineering/scaling-airbnbs-payment-platform-43ebfc99b324
   — Billing Interface API (discrete billable items, Kafka platform events), Payments Gateway
   (append-only, asynchronous payments), Financial Data Pipeline (Spark, double-entry
   bookkeeping). Context for the shape; the Orpheus post is the one implemented.

### Stripe — Billing, Payments, Ledger, webhooks, retries

3. **"How subscriptions work"**, Stripe docs.
   https://docs.stripe.com/billing/subscriptions/overview
   — Product → Price → Customer → Subscription → Invoice → PaymentIntent; lifecycle
   `trialing → active`, failed first payment `incomplete` (23-hour window, then
   `incomplete_expired`), failed renewal `past_due`, then `canceled` / `unpaid` / remain
   `past_due` / `paused` per settings; `unpaid` still generates draft invoices but makes no
   payment attempts.
4. **"How the Billing APIs work"**, Stripe docs.
   https://docs.stripe.com/billing/billing-apis
   — the Product → Price → Subscription → Invoice → PaymentIntent chain.
5. **"Stripe's payments APIs: The first 10 years"**, stripe.dev.
   https://stripe.dev/blog/payment-api-design
   — PaymentIntents + PaymentMethods (2018): one server-side state machine,
   `requires_payment_method → requires_confirmation → requires_action → processing →
   succeeded`, deliberately with **no terminal `failed`**; webhook
   `payment_intent.succeeded` drives fulfilment off the critical path.
6. **"Ledger: Stripe's system for tracking and validating money movement"**, stripe.dev.
   https://stripe.dev/blog/ledger-stripe-system-for-tracking-and-validating-money-movement
   — immutable ledger, corrections by revert + reprocess, double-entry as a correctness proof
   (clearing accounts must zero out). Corroborates the ledger this project already had (ADR
   0002); nothing new was taken from it.
7. **"Idempotent requests"**, Stripe docs.
   https://docs.stripe.com/api/idempotent_requests
   — `Idempotency-Key` header; Stripe saves status code + body of the first request and
   replays it, including failures; keys ≤ 255 chars, removed after ≥ 24 h.
8. **"Receive Stripe events in your webhook endpoint"**, Stripe docs.
   https://docs.stripe.com/webhooks
   — verify `Stripe-Signature` (HMAC, `whsec_` secret) on the **raw body**; return 2xx before
   complex logic; retries up to 3 days, no ordering guarantee, dedupe on `event.id`.
9. **"Automate payment retries (Smart Retries)"**, Stripe docs.
   https://docs.stripe.com/billing/revenue-recovery/smart-retries
   — on by default for new accounts: **up to 8 retries within 2 weeks**; **no retry** on hard
   declines (`lost_card`, `stolen_card`, `incorrect_number`, …), no payment method, or
   unsupported methods. After retries: cancel / unpaid / remain `past_due` / pause, per
   settings.
10. **"How we built it: Usage-based billing"**, Taras Mitran & Karan Dhabalia, Stripe,
    2025-01-28. https://stripe.com/blog/how-we-built-it-usage-based-billing
    — async edge, fast path / slow path, reconciliation metadata. Read for context; not
    implemented (this project's metering path is synchronous ingest + Kafka, unchanged).

The full research report these links were verified from is
`~/workspace/research_notes/real-company-payment-billing-projects-20261211-0148/report.md`
(verified 2026-12-11). The Kill Bill / OpenMeter / Lago report is
`~/workspace/research_notes/best-payment-billing-projects-20261211-0145/report.md` —
secondary reference only.

## What was taken from each source

| Pattern | Source | Where it lives here |
|---|---|---|
| Pre-RPC / RPC / Post-RPC, no network in DB phases, no DB in RPC, one transaction per DB phase opened by the library | Airbnb Orpheus (1) | `payments/…/OrpheusPaymentExecutor.java` (ADR 0015) |
| Idempotency tables on the sharded master, never a replica; status query before re-charge on retry | Airbnb Orpheus (1) | `ledgerflow-app/…/idempotency/ShardedIdempotencyMaster.java` (ADR 0017) |
| Retryable vs non-retryable classification; misclassification is a correctness bug | Airbnb Orpheus (1) | `payments/…/PaymentFailureClassifier.java` |
| Product → Price → Subscription → Invoice → PaymentIntent | Stripe Billing (3, 4) | `billing-core/…/Product.java`, `Price.java`, `Subscription.java` (ADR 0016) |
| Subscription lifecycle incl. incomplete / incomplete_expired / past_due / unpaid / paused | Stripe Billing (3) | `billing-core/…/SubscriptionStatus.java` |
| PaymentIntent state machine, no terminal failed | Stripe Payments (5) | `payments/…/PaymentIntentStatus.java`, `PaymentIntent.java` |
| Smart Retries: 8 retries / 2 weeks, no retry on hard declines | Stripe (9) | `billing-core/…/DunningPolicy.java`, `DunningSettings.java` |
| Idempotency-Key replays the saved response *including* failures | Stripe (7) | `OrpheusPaymentExecutor` + `ShardedIdempotencyMaster` (402 stored, not just 2xx) |
| Webhook: verify HMAC on raw body, dedupe on event.id, fulfil off the critical path, never trust the payload amount | Stripe (8, 5) | `payments/…/StripeWebhookVerifier.java`, `StripeWebhookService.java`, `ledgerflow-app/…/web/StripeWebhookController.java` (ADR 0018) |
| Immutable ledger, corrections by reversal, double-entry as proof | Stripe Ledger (6), Airbnb (2) | Already existed (ADR 0002); unchanged by this change |

## What was deliberately NOT copied — and why

- **No code.** Orpheus and Stripe's systems are closed-source. Every class above was written
  from scratch for this project, from the *descriptions* in the posts. The only things taken
  verbatim are the published state names, decline-code names, and the `t=…,v1=…` signature
  header format — a taxonomy and a wire format, not code.
- **No Stripe SDK, no Stripe account, no real PSP.** The wired provider is
  `SimulatedPaymentProvider`: deterministic, in-memory, no network, no real money. The
  webhook endpoint answers 503 until a real signing secret is configured. A real PSP
  integration is a second `PaymentProvider` implementation, not a flag flip.
- **No ML-chosen retry times.** Stripe's Smart Retries picks retry times with a model
  (device-presentation signals, best local time). This project uses a fixed schedule
  (1 h, 6 h, 1 d, 2 d, 3 d, 5 d, 7 d, 10 d — 8 retries inside 14 days) and says so in ADR
  0016 and `DunningSettings`.
- **No 23-hour incomplete window, no renewal scheduler.** Stripe expires `incomplete`
  subscriptions after 23 hours and renews on a schedule. The states and transitions exist
  here; the jobs that would drive them do not, and are listed as gaps, not implied.
- **No multi-database sharding.** The idempotency master shards by key, but all 16 shards
  live on the single Postgres master today. Sharding is the routing concept, not a deployed
  topology.
- **No scale numbers.** Nothing in this document claims Stripe's or Airbnb's throughput,
  availability, or transaction counts for this project. The project's own load story is
  unchanged: no load test has been run, and no latency or throughput numbers are claimed
  (see README, Performance).
- **No proration maths from Stripe.** Stripe computes proration in its own service; this
  project's cent-exact proration (`ProrationService`) predates this change and is unchanged,
  except for the new IMMEDIATE / NEXT_CYCLE behaviour choice.

## Honest limits of this modelling

1. The simulated provider proves the *structure* of the Orpheus phases (order, transaction
   boundaries, replay, status-query-before-retry). It cannot prove behaviour against a real
   PSP — timeouts, duplicate charges at the provider, and webhook delivery are all simulated.
2. The charge path is synchronous (the API call returns the outcome). Airbnb's and Stripe's
   production paths are largely asynchronous; this project documents that as a known
   difference (ADR 0015), not as an equivalence.
3. The webhook endpoint has never received a real Stripe delivery. The first real delivery
   is a verification step: configure `STRIPE_WEBHOOK_SECRET`, send a test event, confirm the
   signature verifies and the invoice fulfils.
4. Dunning has no scheduler: retries are decided (`next_retry_at` is stored) but nothing
   runs them yet. A retry only happens when a charge is attempted — by a caller, or by the
   future scheduler.
