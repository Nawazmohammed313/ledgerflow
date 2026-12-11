# ADR 0018 — Stripe webhooks: verify, dedupe, fulfil

- Status: Accepted
- Date: 2026-12-11

## Context

A charge can complete asynchronously: the customer authenticates (3-D Secure) after the API
call returns, or the PSP retries a notification. Stripe's model is that the webhook —
not the synchronous API response — drives fulfilment off the critical path
(`payment_intent.succeeded` → fulfil). Webhooks are at-least-once, unordered, and untrusted
until verified: Stripe retries for up to 3 days, gives no ordering guarantee, and signs every
event (`Stripe-Signature` HMAC over the raw body). The previous `docs/payments-extension.md`
described this as "not implemented"; the endpoint now exists, with a demo provider that never
sends webhooks, so the verification + dedupe + fulfilment path is real but the sender is not.

## Decision

- `POST /api/v1/webhooks/stripe` (`StripeWebhookController`, ledgerflow-app). Guards, in
  order: (1) a webhook secret must be configured (`STRIPE_WEBHOOK_SECRET`, empty by default —
  the endpoint answers 503 while it is unset, rather than accepting unverifiable events);
  (2) verify the `Stripe-Signature` HMAC-SHA256 on the **raw body bytes** before parsing
  anything, with Stripe's 5-minute timestamp tolerance and a constant-time compare
  (`StripeWebhookVerifier`, JDK crypto only — no Stripe SDK is on the classpath, and a real
  integration should use Stripe's official library for this instead); (3) dedupe on
  `event.id` via `processed_events` (a redelivery is a 200 no-op, like a redelivered Kafka
  event); (4) fulfil via `StripeWebhookService`.
- Handled types: `payment_intent.succeeded` → `PaymentService.fulfilFromWebhook` (apply the
  payment + balanced ledger posting, but only when the invoice is OPEN and the event amount
  and currency match the local invoice — the payload's amount is never trusted over the local
  invoice); `payment_intent.payment_failed` → record the decline on the intent
  (`AUTHENTICATION_REQUIRED` moves the intent to REQUIRES_ACTION instead of failing it).
  Unknown types are acknowledged (200, "ignored"), never failed — an event type we do not
  understand must not be retried for 3 days.
- Every handler is idempotent independently of the dedupe: a second `payment_intent.succeeded`
  for an already-PAID invoice is a no-op. Dedupe is a safety net, not the only guard.
- The endpoint is permitAll in `SecurityConfig` — Stripe cannot carry a Bearer token, and
  the signature is the authentication for this one path. No other endpoint's auth posture
  changes.

## Alternatives considered

- **Trust the payload and fulfil on amount alone:** rejected — that is reconciliation's job
  (ADR 0005), and a mismatched amount must be investigated, not auto-posted.
- **Return 5xx for unknown event types so Stripe retries:** rejected — retrying an event we
  will never understand wastes 3 days of retries; acknowledge and log instead.
- **Use Stripe's Java SDK for verification:** the correct choice for a real integration, but
  there is no real Stripe account here and adding the SDK for one HMAC would imply an
  integration that does not exist. The verifier is 60 lines of JDK crypto, documented as
  "replace with the official library when a real account is wired".

## Consequences

- Good: the async completion path exists and is tested (verifier vectors, service routing,
  controller guard order), so a real PSP integration plugs into a working shape.
- Good: fulfilment cannot double-apply a payment, even if dedupe fails.
- Bad: with no webhook secret configured the endpoint is inert (503) — correct, but it means
  the live path is untested against a real Stripe delivery. The first real delivery is a
  verification step, listed in `docs/real-world-model.md`.
- Bad: webhook events carry the PSP's view of amounts; the amount-mismatch refusal logs a
  warning but has no alert wired (see `docs/alerts.md` — follow-up, not done here).
