# LedgerFlow — edge cases handled

Every row below is implemented in code and covered by a named test in
this repo. "Behaviour" is what the system does; "Test" is the test that
pins it. Nothing in this file is aspirational: if it is not in code and
in a test, it is listed under **Known gaps** instead.

Verification status (Dec 2026): the Java tests in this file were written
in a build VM without Java/Maven/Docker, so they are **not yet run**.
`mvn test` must be run in CI / a dev machine before treating them as
green; see "Verification" at the bottom. The Python-equivalent checks
in centledger's invoice parser *were* run (21 passed).

Inspiration credit: the domain model follows the Kill Bill billing
model (subscription lifecycle, proration, double-entry ledger).

## Billing / proration

| Edge case | Behaviour | Test |
|---|---|---|
| Mid-cycle upgrade | Charge only for remaining days, cent-exact, half-up | `ProrationServiceTest.midMonthUpgradeChargesOnlyRemainingDays` |
| Mid-cycle downgrade | Negative net = credit for unused remainder | `ProrationServiceTest.downgradeProducesCredit`, `ProrationEdgeCasesTest.downgradeToFreePlanProducesFullCreditForRemainder` |
| Downgrade to a free ($0) plan | Full credit for the remainder, no charge leg | `ProrationEdgeCasesTest.downgradeToFreePlanProducesFullCreditForRemainder` |
| Change on period start | Full-period difference (credit old price, charge new price) | `ProrationEdgeCasesTest.changeOnPeriodStartChargesFullDifference` |
| Change on period end | Net 0 — nothing remains to prorate | `ProrationEdgeCasesTest.changeOnPeriodEndIsZeroNet` |
| Change outside the period | `IllegalArgumentException`, nothing written | `ProrationServiceTest.changeOutsidePeriodIsRejected` |
| Same plan | Net 0 | `ProrationServiceTest.samePlanChangeIsZero` |
| Leap-year February (29 days) | Proration uses 29 days, not 28 | `ProrationServiceTest.leapYearFebruaryHas29Days`, `ProrationEdgeCasesTest.leapYearFebruaryProrationUses29Days` |
| Month-end start (31 Jan) | Next billing date clamps to 28 Feb (29 Feb in a leap year), never 2/3 Mar | `BillingDatesTest.january31MonthlyRenewsFebruary28InCommonYear`, `...February29InLeapYear` |
| Leap-day annual (29 Feb 2028) | Renews 28 Feb 2029 | `BillingDatesTest.leapDayAnnualRenewsFebruary28NextYear` |
| 31 Dec monthly | Rolls to 31 Jan | `BillingDatesTest.december31MonthlyRollsToJanuary31` |
| DST spring-forward / fall-back | Period boundaries are `LocalDate`s; instants derive via `atStartOfDay(zone)`, which resolves the missing/duplicated hour instead of shifting a day | `BillingDatesTest.springForwardMidnightResolvesToFirstValidInstant`, `...fallBackDayIs25HoursButStillOneBillingDate` |
| Currency mismatch on plan change | `IllegalArgumentException` — USD and EUR prices are never silently mixed (previously the net mixed currencies) | `ProrationEdgeCasesTest.currencyMismatchIsRejectedNotSilentlyMixed` |
| Quantity > 1 on plan change | Proration uses quantity × plan price (previously quantity was silently ignored) | `SubscriptionServiceEdgeCasesTest.changePlanIsQuantityAware` |
| Negative amount proration | Rounds half-up away from zero (-101¢ × ½ = -51¢, not -50¢) | `MoneyEdgeCasesTest.negativeProrationRoundsHalfUpAwayFromZero` |
| Negative proration fraction | Rejected — a negative fraction is a caller error | `MoneyEdgeCasesTest.negativeNumeratorIsRejected` |
| Money overflow | `Math.addExact`/`multiplyExact` throw `ArithmeticException` instead of wrapping | `MoneyEdgeCasesTest.overflowThrowsInsteadOfWrapping` |
| Cancellation mid-period | Credit = unused remainder only (`ProrationService.cancelCreditCents`); the credit is a ledger credit, never netted silently | `ProrationEdgeCasesTest.cancelMidPeriodRefundsUnusedRemainderOnly` |
| Cancellation on period start / end | Full refund / zero refund respectively | `ProrationEdgeCasesTest.cancelOnPeriodStartRefundsWholePeriod`, `...OnPeriodEndRefundsNothing` |
| Cancellation outside the period | Rejected | `ProrationEdgeCasesTest.cancelOutsidePeriodIsRejected` |
| Cancel at period end | Subscription stays ACTIVE and billable until period end; flag only, revocable | `SubscriptionServiceEdgeCasesTest.cancelAtPeriodEndKeepsSubscriptionActive`, `...scheduledCancellationCanBeRevoked` |
| Plan change / cancel-at-period-end on a CANCELLED subscription | `IllegalStateTransitionException` | `SubscriptionServiceEdgeCasesTest.changePlanOnCancelledSubscriptionIsRejected`, `...cancelAtPeriodEndOnCancelledSubscriptionIsRejected` |
| Tenant with no subscriptions | Empty list, not null / error | `SubscriptionServiceEdgeCasesTest.tenantWithNoSubscriptionsGetsEmptyListNotNullOrError` |
| Zero quantity on create | Rejected | `SubscriptionServiceEdgeCasesTest.createRejectsZeroQuantity` |

## Invoices & payments

| Edge case | Behaviour | Test |
|---|---|---|
| Partial payment | Accumulates in `amountPaidCents`; invoice stays OPEN until fully paid, then flips to PAID | `InvoicePaymentTest.partialPaymentsAccumulateAndCompleteOnFullAmount` |
| Same invoice paid twice | Second payment rejected — PAID is terminal, payments only apply to OPEN invoices | `InvoicePaymentTest.sameInvoicePaidTwiceIsRejected` |
| Overpayment | Rejected with the due amount in the message; the excess is a credit/refund decision, never absorbed | `InvoicePaymentTest.overpaymentIsRejectedNotAbsorbed` |
| Payment in the wrong currency | Rejected — a EUR payment never settles a USD invoice | `InvoicePaymentTest.paymentInWrongCurrencyIsRejected` |
| Zero / negative payment | Rejected (a $0 payment is not a payment) | `InvoicePaymentTest.zeroOrNegativePaymentIsRejected` |
| Payment on a DRAFT invoice | Rejected — invoice must be issued (OPEN) first | `InvoicePaymentTest.paymentOnDraftInvoiceIsRejected` |
| Zero-amount invoice | Allowed to generate/issue; settled with `markPaid()`, not with a $0 payment | `InvoicePaymentTest.zeroAmountInvoiceCanBeIssuedAndMarkedPaid` |
| Negative invoice amount | Rejected at generate time | `InvoicePaymentTest.generateRejectsNegativeAmount` |
| Voiding a partially-paid invoice | Rejected — refund first, then void (otherwise the collected money is orphaned) | `InvoicePaymentTest.voidingAPartiallyPaidInvoiceIsRejected` |
| PAID / VOID are terminal | State machine rejects any further transition | `InvoiceStateMachineTest.paidIsTerminal`, `...draftCannotBePaidDirectly` |

## Ledger

| Edge case | Behaviour | Test |
|---|---|---|
| Unbalanced posting | Rejected, nothing written | `LedgerServiceTest.unbalancedPostingIsRejected` |
| Single-line posting | Rejected | `LedgerServiceTest.singleLinePostingIsRejected` |
| Blank / null reference | Rejected — every posting needs a reference for audit | `LedgerEdgeCasesTest.postRejectsBlankOrNullReference` |
| Zero-value leg | Rejected in `LedgerLine` (a line must move money) | `LedgerEdgeCasesTest.zeroLineIsRejectedByLedgerLine` |
| Refund / credit | `postReversal` swaps every leg debit↔credit; original stays in the audit trail, pair nets to zero | `LedgerEdgeCasesTest.postReversalCreatesBalancedReversalEntry`, `...reversalSwapsEveryLeg` |
| Double refund | Two reversals would double-refund: callers must check for an existing `:reversal` posting first (see runbook §7) | documented only — no automatic guard; see Known gaps |
| Split posting (revenue + tax) | Multi-leg postings must still balance to the cent | `LedgerEdgeCasesTest.multiLegPostingMustStillBalance` |
| Negative (credit-heavy) balance | Valid data, returned as-is (e.g. revenue at -4999) | `LedgerEdgeCasesTest.negativeBalanceIsAValidCreditHeavyBalance` |
| Tampered hash chain | `verifyChain()` returns false at the first bad link | `LedgerServiceTest.hashChainDetectsTampering` |
| Empty ledger | `verifyChain()` is true; balance is 0 | `LedgerEdgeCasesTest.verifyChainOnEmptyLedgerIsTrue` |

## Reconciliation

| Edge case | Behaviour | Test |
|---|---|---|
| Exact match | Reference + amount + currency on an OPEN invoice → PAID, score 1.0 | `ReconciliationServiceTest.exactMatchWins` |
| Heuristic match (truncated reference) | Amount within 1¢ and date within ±3 days, score ≥ 0.80 | `ReconciliationServiceTest.heuristicMatchWithinToleranceAndDateWindow` |
| Score exactly 0.80 | Matches (threshold is inclusive): amount exact, date 2 days out | `ReconciliationEdgeCasesTest.heuristicScoreExactlyAtThresholdMatches` |
| Score 0.70 (just below) | Exception queue, never auto-matched | `ReconciliationEdgeCasesTest.heuristicJustBelowThresholdGoesToException` |
| 1¢ difference (e.g. a fee) | Admitted as a candidate by the 1¢ tolerance but scores 0.70 < 0.80 → exception for human review, never auto-matched | `ReconciliationEdgeCasesTest.oneCentDifferenceNeverReachesThreshold` |
| Currency mismatch | Never matches, even for the same amount/reference → exception | `ReconciliationEdgeCasesTest.currencyMismatchGoesToException` |
| Duplicate bank-feed row | Same transaction id twice in one run: first settles, copy → exception | `ReconciliationEdgeCasesTest.duplicateBankFeedRowGoesToException` |
| Same invoice paid twice (two bank rows) | First row settles it; second row → exception, invoice is not "paid" twice | `ReconciliationEdgeCasesTest.sameInvoicePaidTwiceByTwoDifferentBankRowsGoesToException` |
| Zero-amount invoice vs zero bank row | Exact-matches | `ReconciliationEdgeCasesTest.zeroAmountInvoiceMatchesZeroBankTransaction` |
| Missing settlement (bank row, no invoice) | Exception queue | `ReconciliationEdgeCasesTest.missingSettlementGoesToExceptionAndMissingLedgerChargeLeavesInvoiceOpen` |
| Missing ledger charge (invoice, no bank row) | Invoice stays OPEN; nothing is auto-paid | same test as above |
| Null / missing bank reference | No NPE — falls through to heuristic, then exception | `ReconciliationEdgeCasesTest.nullReferenceDoesNotThrow` |
| Far date (outside ±3 days) | Exception | `ReconciliationServiceTest.farDateGoesToException` |

## Metering (ledgerflow module)

| Edge case | Behaviour | Test |
|---|---|---|
| Duplicate event id (replay) | Ignored — `ingest` returns false | `MeteringServiceTest.duplicateEventIsIgnored` |
| Negative quantity | Rejected at construction — negative usage is not a refund | `MeteringEdgeCasesTest.negativeQuantityIsRejectedAtConstruction` |
| Blank event / subscription / metric | Rejected | `MeteringEdgeCasesTest.blankIdentifiersAreRejected` |
| Zero-quantity heartbeat | Accepted, bills 0 | `MeteringEdgeCasesTest.zeroQuantityHeartbeatIsAcceptedButBillsNothing` |
| Unknown subscription | Totals 0, price 0 | `MeteringEdgeCasesTest.unknownSubscriptionTotalsZero` |
| Pricing overflow | `ArithmeticException`, never a wrapped total | `MeteringEdgeCasesTest.pricingOverflowThrowsInsteadOfWrapping` |

## Idempotency & Kafka consumers

| Edge case | Behaviour | Test |
|---|---|---|
| Duplicate `Idempotency-Key`, same request | Stored response replayed, controller never runs | `IdempotencyFilterTest` (pre-existing) |
| Same key, different body | 409 Conflict (SHA-256 fingerprint over method + path + body) | `IdempotencyFilterTest` (pre-existing); `IdempotencyFingerprintTest.differentFingerprintIsAConflict` |
| Same key, same body | Not a conflict — replay | `IdempotencyFingerprintTest.sameFingerprintIsNotAConflict` |
| Unknown fingerprint | Fails open to replay, never a false 409 | `IdempotencyFingerprintTest.nullFingerprintNeverConflicts` |
| Duplicate billing event (Kafka redelivery) | Skipped via `ProcessedEvent` | `BillingEventConsumerEdgeCasesTest.duplicateEventIsSkipped` |
| Null / blank Kafka payload | Logged and skipped; no invoice, no throw, partition never stalls | `BillingEventConsumerEdgeCasesTest.nullPayloadIsSkippedWithoutInvoice`, `...blankPayloadIsSkippedWithoutInvoice` |
| Non-numeric `amountCents` | Logged and skipped; no invoice generated | `BillingEventConsumerEdgeCasesTest.malformedAmountIsSkippedNotRetried` |
| Missing `subscriptionId` / `amountCents` / `currency` | Logged and skipped | `BillingEventConsumerEdgeCasesTest.missingSubscriptionIdIsSkipped`, `...missingAmountIsSkipped` |
| Unknown event type | Acknowledged, eventId recorded as processed, no side effect | `BillingEventConsumerEdgeCasesTest.unknownEventTypeIsRecordedAsProcessedButGeneratesNothing` |
| Truncated / unterminated JSON | `extract` returns null instead of throwing (`StringIndexOutOfBounds`) | `BillingEventConsumerEdgeCasesTest.extractHandlesNullTruncatedAndMissingFields` |
| Metering consumer poison event | 3 attempts with backoff, then DLQ (`metering.usage.dlq`); `@DltHandler` logs for manual review | pre-existing `MeteringEventConsumer` + runbook §4 |

## Failure modes & runbook

What happens, what is logged, where it goes, how to replay safely:

1. **Unbalanced / invalid ledger posting** — `IllegalArgumentException` /
   `UnbalancedPostingException` before any write; nothing lands. Fix the
   caller; no replay needed.
2. **Reconciliation exception** — bank row status `EXCEPTION`, visible in
   the exceptions queue (`ReconciliationService.exceptions()` / frontend
   `/exceptions`). A human matches it manually; never auto-match below
   0.80. A duplicate feed row or a second payment of the same invoice
   lands here too — check whether the first row already settled it
   before acting.
3. **Failed / partial payment** — invoice stays OPEN with `amountPaidCents`
   recorded. Do not void it (rejected while paid > 0); refund via a
   ledger reversal, then void.
4. **Malformed Kafka billing event** — `ERROR` log
   (`Malformed SUBSCRIPTION_CREATED event … skipping`), no invoice, no
   DLQ (the listener has no DLQ; the record is acknowledged). Fix the
   producer and re-publish with a new eventId; never hand-edit a payload
   in place.
5. **Metering poison event** — after 3 attempts it is in
   `metering.usage.dlq`. Replay by fixing the producer and re-publishing;
   `MeteringService.ingest` dedups on eventId, so a replay of an event
   that already landed is a no-op.
6. **Duplicate charge reported** — see `docs/runbooks.md` §5: check the
   `Idempotency-Key` record, then `processed_events`, then remedy with a
   reversing ledger entry — never delete rows.
7. **Refund / double refund** — a refund is `postReversal` (reference
   `<original>:reversal`). Before refunding, check no `:reversal`
   posting exists for that reference; two reversals double-refund.

## Known gaps (honest, not hidden)

- **Concurrent duplicate billing event:** the `ProcessedEvent`
  exists-check and the invoice generation are not atomic, so two
  concurrent deliveries of the same eventId (e.g. across a rebalance)
  could both generate an invoice. The `ProcessedEvent` primary key makes
  the second *record* fail, but the invoice already exists. Fix: a
  unique constraint on the invoice's source event id. See the class
  javadoc on `BillingEventConsumer`.
- **Double refund:** no automatic guard against reversing the same
  posting twice; the check is procedural (runbook §7 above).
- **No auth in v0.1** (documented in `docs/adr/0009-demo-security-posture.md`
  and `SECURITY.md`); tenant isolation is by `TenantFilter` + tenant-scoped
  lookups, not by authentication.
- **Outbox:** ledgerflow has a transactional outbox; the dual-write
  window it closes is documented in ADR 0003/0008.

## Verification

```bash
./mvnw test          # all modules; needs Java 21 + Maven + network for deps
```

Java tests were written in a VM without Java/Maven/Docker and have not
been run yet. Python checks do not apply to this repo. Do not claim a
green build until `mvn test` has actually passed.
