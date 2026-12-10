# Payments extension — how Stripe webhooks would fit (not implemented)

Ledgerflow has **no payment provider integration**. That is deliberate:
the project demonstrates billing, ledger and reconciliation; charging a
card is a separate concern, and the sibling project centledger is the
one that implements Stripe webhooks (test mode only).

This note records the design so the extension is a known quantity, not
a vague "add Stripe later".

## If Stripe were added

1. **Webhook endpoint** `POST /api/v1/webhooks/stripe`, raw body
   preserved (signature verification needs the exact bytes).
2. **Verify the signature** with Stripe's signing secret and the
   `Stripe-Signature` header, using Stripe's official library, before
   parsing anything. Reject unverified requests with 400; never act
   on an unverified event.
3. **Deduplicate on Stripe's event id** (`evt_…`) via the existing
   `processed_events` table — a retried webhook is a no-op, exactly
   like a redelivered Kafka event.
4. **Map events to the existing state machines:** `invoice.paid` →
   `InvoiceService.markPaid()` + a balanced ledger posting;
   `customer.subscription.deleted` → subscription cancel. Out-of-order
   delivery must be tolerated: a `invoice.paid` for an already-PAID
   invoice is a no-op, not an error.
5. **Secrets:** the webhook signing secret comes from the environment /
   a secrets manager, never from the repo.

## What not to do

- Do not trust the event payload's amount without comparing it to the
  local invoice amount.
- Do not auto-match a payment to an invoice by amount alone — that is
  reconciliation's job (ADR 0005), and it needs the same confidence
  threshold.
