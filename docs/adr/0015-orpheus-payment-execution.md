# ADR 0015 — Orpheus-style payment execution: Pre-RPC / RPC / Post-RPC

- Status: Accepted
- Date: 2026-12-11

## Context

Charging a card is a network call to an outside system. The old code path recorded a payment
locally (`InvoiceService.applyPayment`) with no external call at all, so there was nothing to
get wrong — and nothing that modelled how a real charge works. A real charge has three failure
shapes a local-only write does not: the call times out after the money moved, the response is
lost, or the same request is retried and charges twice. Two-phase commit is not viable across
an external PSP, so the safety has to come from the structure of the call, not from a
distributed transaction.

Airbnb published exactly this structure for its payments platform ("Avoiding double payments
in a distributed payments system", Jon Chew & Ninad Khisti, 2019-04-16 — see
`docs/real-world-model.md`): its Orpheus library splits every client write into Pre-RPC,
RPC and Post-RPC phases with strict ground rules.

## Decision

- Every external payment call in LedgerFlow runs through `OrpheusPaymentExecutor`
  (`payments` module), in three phases:
  1. **Pre-RPC** — one transaction, opened by the executor: reserve the idempotency key in
     the sharded master (ADR 0017), then run the caller's validation + PaymentIntent creation
     in the *same* transaction, so library and application writes commit together or not at
     all. A completed key replays its stored response and the caller's work never runs.
  2. **RPC** — the PSP call only. No database access, no store call, no transaction. On a
     transient failure the executor first does an **idempotent status query** — if the first
     charge went through and only its response was lost, the query finds it and no second
     charge is attempted — and only then retries the charge once, with the same key. Bounded:
     at most two charge attempts.
  3. **Post-RPC** — one transaction: persist the outcome (PaymentIntent status, invoice
     payment, balanced ledger posting, dunning state) and mark the reservation COMPLETED with
     the stored response, in the same commit.
- Failures are classified **retryable vs non-retryable** (`PaymentFailureClassifier`): hard
  declines (lost/stolen card, incorrect number, expired card, invalid CVC, fraud) are never
  retried; soft/transient failures (insufficient funds, processing errors, rate limits,
  timeouts) go through the bounded dunning schedule (ADR 0016). Misclassification is itself a
  correctness bug: a permanent failure treated as retryable burns retries and can
  double-charge; a transient failure treated as permanent strands the payment.
- The PSP boundary is the `PaymentProvider` interface. The only implementation wired in is
  `SimulatedPaymentProvider` — deterministic, in-memory, no network, no real money. A real
  PSP is a second implementation backed by that PSP's SDK; the executor does not change.
- The main charge path (`PaymentService.chargeInvoice`, `POST /api/v1/invoices/{id}/charge`)
  is wired through the executor. Webhook fulfilment is deliberately NOT run through it: it
  makes no external call, so plain `@Transactional` is the right tool (ADR 0018).

## Alternatives considered

- **Charge inside one `@Transactional` service method** (call the PSP, then write the result):
  a timeout after the money moved leaves the local state unknowable, and a retry
  double-charges. Rejected — this is the failure the pattern exists to prevent.
- **A standalone idempotency service** (a separate deployable the executor calls over HTTP):
  rejected for Airbnb's own reason — an extra hop with the same failure modes, plus latency.
  Orpheus is a library, not a service; ours is a Spring bean in the `payments` module.
- **Outbox the charge and let a worker call the PSP**: reasonable for renewals at scale, but
  it changes the API contract (charge becomes asynchronous) and the demo charge endpoint is
  synchronous by design. Noted as a follow-up, not done here.

## Consequences

- Good: a retried charge replays instead of double-charging; a lost response is recovered by
  status query instead of a blind second charge; the phase rules are enforced by construction
  (the executor never calls the store inside the RPC phase).
- Good: the failure taxonomy is in one place, shared by the charge path and dunning.
- Bad: three phases are more code than one method, and every new PSP operation must go
  through the executor — a shortcut (calling the provider directly) silently drops the safety.
- Bad: the simulated provider proves the *structure*, not a real PSP integration. The
  executor's retry/status-query behaviour against a real PSP is unverified until a real
  adapter exists.
- Known gap: a charge whose Post-RPC transaction rolls back after the PSP charged leaves the
  local payment unrecorded; the next retry recovers via provider-side idempotency (same key
  returns the first result) and the intent row is reused by key. This is documented in
  `PaymentService`, not hidden.
