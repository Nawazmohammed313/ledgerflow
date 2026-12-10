# Testing

## How to run

```bash
./mvnw test                    # unit tests (no infrastructure needed)
./mvnw verify -Pintegration    # Testcontainers integration tests (Postgres + Kafka)
cd frontend && npm test     # Vitest: formatCents unit test
```

## Coverage

JaCoCo is configured in the parent `pom.xml` (`prepare-agent` +
`report`); run `./mvnw verify` and open
`ledgerflow-app/target/site/jacoco/index.html` (and the per-module
equivalents). **No coverage percentage is claimed here** — no JVM was
available in the environment where this repo was assembled, so the
suite has not been executed there and no coverage number has been
measured. Run the suite and record the number before quoting it.

## Unit tests in the repo

| Test | What it proves | File |
|---|---|---|
| `ProrationServiceTest` (5 tests) | Cent-exact proration, mid-month upgrade, downgrade credit, leap-year February, out-of-period rejection, same-plan zero | `billing-core/src/test/…/ProrationServiceTest.java` |
| `SubscriptionStateMachineTest` (3) | TRIALING→ACTIVE allowed; CANCELLED terminal; ACTIVE cannot return to TRIALING | `billing-core/src/test/…/SubscriptionStateMachineTest.java` |
| `LedgerServiceTest` (4) | Balanced posting accepted + hash-chained; unbalanced rejected; hash chain detects tampering; single-line rejected | `ledger/src/test/…/LedgerServiceTest.java` |
| `InvoiceStateMachineTest` (3) | DRAFT→OPEN→PAID; PAID terminal; DRAFT cannot be paid directly | `invoicing/src/test/…/InvoiceStateMachineTest.java` |
| `ReconciliationServiceTest` (4) | Exact match wins; heuristic within tolerance/date window; far date → exception; run marks unmatched as exception | `reconciliation/src/test/…/ReconciliationServiceTest.java` |
| `MeteringServiceTest` (2) | Duplicate event ignored; pricing = quantity × unit price | `metering/src/test/…/MeteringServiceTest.java` |
| `IdempotencyServiceTest` (3) | Replay returns stored response; store writes with 24 h TTL; unknown key → empty | `ledgerflow-app/src/test/…/IdempotencyServiceTest.java` |
| `TenantFilterTest` (3) | Header tenant resolved; missing header defaults; invalid tenant → 400; context cleared | `ledgerflow-app/src/test/…/TenantFilterTest.java` |

Total: 27 unit tests across 8 test classes. Integration tests
(Testcontainers) are declared in the `integration` Maven profile; the
profile and dependencies are wired, and the first integration test
class is a roadmap item — see `CHANGELOG.md`.
