# ADR 0005 — Two-phase reconciliation matching

- Status: Accepted
- Date: 2026-12-09

## Context

Bank transactions arrive without a reliable invoice reference: references
are truncated, amounts are rounded by fees, and settlement lags the invoice
by days. A single exact-match rule leaves most transactions unmatched; a
purely fuzzy rule over-matches and books money to the wrong invoice.

## Decision

Phase 1 — exact: reference + amount + currency must match an open invoice.
Phase 2 — heuristic, only for the remainder: same amount within a tolerance
(±1 cent after fee adjustment) and settlement date within ±3 days of the
invoice date, scored by amount closeness + date closeness + payee-name
similarity; matches below a 0.80 confidence threshold are *not* auto-matched.
Anything still unmatched goes to the exceptions queue for human review, with
the top-3 candidate invoices attached.

## Consequences

- Good: high auto-match rate without silent mis-posting; every decision
  (matched / suggested / exception) is recorded with its score and rule.
- Bad: the heuristic needs tuning per payment provider; the exceptions queue
  is a real operational surface and must be staffed — the dashboard surfaces
  its size prominently.
