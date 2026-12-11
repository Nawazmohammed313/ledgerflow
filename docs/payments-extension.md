# Payments extension — what exists, and what a real Stripe integration still needs

LedgerFlow has **no real payment provider integration**. What it has now, since the
Orpheus/Stripe-Billing change (ADRs 0015–0018), is the *structure* a real integration plugs
into — the charge path, the webhook endpoint, and the failure taxonomy — wired to a
deterministic simulated provider that performs no network I/O and moves no real money.

## What exists now

1. **Charge path** — `POST /api/v1/invoices/{id}/charge`, run through
   `OrpheusPaymentExecutor` (Pre-RPC reserve → RPC charge → Post-RPC persist). The PSP
   adapter is the `PaymentProvider` interface; the only implementation is
   `SimulatedPaymentProvider` (scenarios: `success`, `insufficient_funds`, `lost_card`,
   `requires_action`, `timeout`). See ADR 0015.
2. **PaymentIntent state machine** — `REQUIRES_PAYMENT_METHOD → REQUIRES_CONFIRMATION →
   REQUIRES_ACTION → PROCESSING → SUCCEEDED`, no terminal FAILED. See ADR 0015.
3. **Webhook endpoint** — `POST /api/v1/webhooks/stripe`: HMAC verification on the raw body
   (`StripeWebhookVerifier`), dedupe on `event.id` via `processed_events`, fulfilment via
   `StripeWebhookService` (`payment_intent.succeeded` pays the invoice;
   `payment_intent.payment_failed` records the decline). The endpoint answers 503 while no
   webhook secret is configured. See ADR 0018.
4. **Failure classification** — `PaymentFailureClassifier`: hard declines are never retried;
   soft/transient failures go through the bounded dunning schedule (ADR 0016).

## What a real Stripe integration still needs

1. **A Stripe account + keys.** Secret key and webhook signing secret (`whsec_…`) from the
   environment / a secrets manager — never from the repo. Set `STRIPE_WEBHOOK_SECRET` first;
   the endpoint stays 503 until then, by design.
2. **A real `PaymentProvider` implementation** backed by Stripe's official Java SDK
   (create + retrieve PaymentIntent, passing the idempotency key through as Stripe's
   `Idempotency-Key`). The simulated provider is then deleted, not extended. The executor,
   the intent state machine, and the controller do not change.
3. **Signature verification via Stripe's official library** (`Webhook.constructEvent`)
   instead of the hand-rolled HMAC in `StripeWebhookVerifier` — the hand-rolled version
   exists only because there is no SDK on the classpath yet, and it is documented as such.
4. **A first real delivery test:** send a Stripe test-mode `payment_intent.succeeded` event
   and confirm the invoice fulfils; send a duplicate and confirm it is a no-op; send a
   tampered event and confirm the 400.
5. **A renewal scheduler** to drive dunning retries (`next_retry_at` is stored, nothing
   runs it yet) and to expire `INCOMPLETE` subscriptions after Stripe's 23-hour window
   (ADR 0016).

## What not to do

- Do not trust the event payload's amount without comparing it to the local invoice amount
  (the fulfilment path already refuses mismatches — keep it that way).
- Do not auto-match a payment to an invoice by amount alone — that is reconciliation's job
  (ADR 0005), and it needs the same confidence threshold.
- Do not call the provider directly from a controller or service: every external payment
  call goes through the Orpheus executor, or the idempotency guarantees silently disappear.
- Do not "test" a real integration against the simulated provider's scenarios and call it a
  Stripe test. The scenarios prove the structure, not the PSP.
