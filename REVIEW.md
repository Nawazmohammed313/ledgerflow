# Reviewing this project — LedgerFlow in 30 seconds

**What it is:** an original, event-driven subscription billing +
payment reconciliation platform (Java 21, Spring Boot 3, Kafka,
Postgres, Redis, Next.js 14), built from scratch as a portfolio
project. Inspired by the *domain model* of Kill Bill — not a fork, no
copied code, synthetic data only.

**The problem it solves:** billing is where "eventually consistent"
meets "never lose a cent". A subscription change must produce an
invoice, a balanced ledger posting, and — days later — a match against
a bank transaction, without double-charging on retry, without losing
an event on crash, and with an audit trail that can prove what happened.

## First 3 files to open

1. **`ledger/src/main/java/com/ledgerflow/ledger/LedgerService.java`**
   — balanced double-entry posting + hash-chained audit trail. The
   money code: validation before any write, cents as `long`.
2. **`reconciliation/src/main/java/com/ledgerflow/reconciliation/ReconciliationService.java`**
   — two-phase matching (exact, then scored heuristic with a 0.80
   threshold) and the decision *not* to auto-match below threshold.
3. **`ledgerflow-app/src/main/java/com/ledgerflow/app/outbox/OutboxPublisher.java`**
   — the transactional-outbox relay: at-least-once publishing with
   `SKIP LOCKED`, and why consumers must be idempotent.

Then: `docs/adr/` (the trade-offs), `docs/runbooks.md` (what happens
when it breaks), `docs/load-test-results.md` (honest: not run yet).

## Design decisions to probe

- **"Why outbox + polling instead of publishing in the request?"**
  → ADR 0003 / ADR 0008: dual writes lose or phantom-publish events;
  polling is the simple relay, CDC is the deferred upgrade.
- **"Why not auto-match the heuristic below 0.80?"** → ADR 0005:
  over-matching books money to the wrong invoice; the exceptions queue
  is the safety valve, and it has to be staffed.
- **"Your tenant isolation is partial — why ship it?"** → ADR 0006:
  subscription scoping is real; ledger/invoicing partitioning is a
  stated limitation with a roadmap, not a hidden gap.
- **"Where are the numbers?"** → `docs/load-test-results.md`:
  no benchmark has been run, so p99 is `null` in the API rather than
  an invented 300 ms. The target, the k6 script, and the method to
  reproduce it are all in the repo.

## 3 interview talking points

1. **Idempotency as a system property, not a header:** the same idea
   at three layers — `Idempotency-Key` on the API (Redis + Postgres),
   `eventId` dedup on Kafka consumers, `eventId` PK on metering
   ingestion. A retry is safe at every boundary.
2. **The ledger as the system of record:** integer cents, balanced
   postings rejected pre-commit, append-only hash-chained entries.
   Corrections are reversing entries — history is never rewritten.
3. **Honest engineering:** the repo labels its own limits (demo-only
   issuer, not a production IdP; partial tenancy; unmeasured p99) in
   ADRs and docs, with a roadmap for each. The strongest signal in a
   portfolio is knowing where the system ends.
4. **Auth as a system property, not a banner:** OAuth2/JWT resource
   server, RBAC Owner/Admin/Member/Read-only, 15-minute access tokens
   with rotating refresh tokens and reuse detection, bcrypt login with
   lockout, TOTP MFA, audit log — and the demo-only parts labelled
   (see `SECURITY.md`, ADR 0013).

## The portfolio set

LedgerFlow is one of three original projects (see `PORTFOLIO.md`):
**ledgerflow** (billing + reconciliation, this repo), **meterflow**
(real-time usage metering), **centledger** (multi-tenant SaaS ledger
with Stripe). Together: event-driven billing at scale, metering, and
the SaaS ledger — the three halves of a billing platform.
