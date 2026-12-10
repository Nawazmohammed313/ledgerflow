# ADR 0002 — Double-entry ledger, money as integer cents, hash-chained audit trail

- Status: Accepted
- Date: 2026-12-09

## Context

A billing platform's ledger is the system of record for money. Floating-point
money loses cents; mutable rows let history be rewritten silently; an
unbalanced posting corrupts every downstream report (MRR, revenue, tax).

## Decision

1. Money is `long` cents everywhere (`Money` value object, currency as ISO code).
   No `float`/`double` in any money path; division rounds half-up to the cent.
2. Every posting is double-entry: sum(debits) == sum(credits) or the
   transaction is rejected before commit (`LedgerService` validates first).
3. Ledger entries are append-only — no UPDATE/DELETE on the entries table;
   corrections are reversing entries.
4. Each entry stores `SHA-256(previousHash || canonical entry bytes)`, forming
   a hash chain. `LedgerService.verifyChain()` recomputes it; a tampered row
   breaks verification at exactly that point.

## Consequences

- Good: balances are provably correct; audits are mechanical; cents never drift.
- Bad: multi-currency needs an explicit FX rate per posting (out of scope for
  v0.1 — single currency per posting, enforced); hash-chain verification is
  O(n) and runs as a scheduled job, not per request.
