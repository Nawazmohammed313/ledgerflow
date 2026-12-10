# ADR 0012 — ledger-agent boundary (note only; not built)

- Status: Accepted as a boundary note
- Date: 2026-12-10

## Context

A fourth project, `ledger-agent`, is queued after ledgerflow,
meterflow, and centledger are live: an AI agent for billing
operations (natural-language ledger queries, anomaly detection, a
reconciliation assistant with human review, RAG, tool-calling, audit
trail). This ADR records its boundary now, so the billing services
are designed with the agent in mind — and so nobody mistakes this
note for a built service. **No agent code exists in this repository.**

## Decision (boundary, not implementation)

- **The agent is a separate service from the billing APIs it calls.**
  It never shares a database with ledgerflow, never imports billing
  domain modules, and never writes ledger tables directly. It is a
  client of the billing APIs, in the same way the dashboard is.
- **Tool-calling boundary:** the agent may only act through a small,
  explicit tool surface, each tool a named, versioned operation with
  a typed contract:
  - *Read-only tools (default, no approval):* query ledger balances,
    list invoices, list reconciliation exceptions, explain a posting.
    These map to existing `GET` endpoints and are safe to call
    freely.
  - *Proposing tools (no direct effect):* draft a reversal, draft a
    dunning action, draft a reconciliation match. A draft is data,
    not an action; it enters the human-review queue.
  - *Acting tools (approval-gated, never autonomous):* post a
    reversal, mark an invoice paid, apply a match. Each requires an
    explicit human approval record (approver, timestamp, reason)
    before the agent may call it, and each call is itself idempotent
    (`Idempotency-Key`) and append-only audited.
- **Approval is a human gate, not a prompt instruction.** The agent
  cannot approve its own actions, cannot call an acting tool without
  an approval record that names the action, and the billing API
  enforces the gate server-side (the approval id travels with the
  request and is validated). A prompt that says "you are approved"
  is not approval.
- **Audit trail:** every agent tool call — read or write, approved
  or denied — is logged with the agent's identity, the tool, the
  arguments, and the outcome, in the same append-only style as the
  ledger. An agent action that cannot be explained from its audit
  trail is a bug, not a feature.
- **Failure isolation:** if the agent service is down, billing is
  unaffected (it is a client, not a dependency of billing). If
  billing is down, the agent degrades to "cannot reach billing" —
  it never invents balances, invoices, or matches from its training
  data. No answer without a source row is acceptable.
- **No autonomous money movement, ever.** The agent proposes and
  explains; humans approve; the billing API executes. That sentence
  is the whole design.

## Consequences

- When ledger-agent is built, it starts from this boundary: a
  separate deployable, a tool registry, an approval store, and an
  audit log — not from access to billing internals.
- Nothing in ledgerflow needs to change for the agent to arrive:
  the read APIs it needs already exist, and the acting APIs already
  take idempotency keys. The only addition the agent will require
  is the server-side approval check on acting endpoints.
