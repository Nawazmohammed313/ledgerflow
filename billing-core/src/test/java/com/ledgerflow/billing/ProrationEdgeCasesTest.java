package com.ledgerflow.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Proration edges beyond the happy path: period boundaries, cancellation, currency. */
class ProrationEdgeCasesTest {
  private final ProrationService proration = new ProrationService();
  private static final LocalDate START = LocalDate.of(2026, 1, 1);
  private static final LocalDate END = LocalDate.of(2026, 2, 1); // 31 days

  @Test
  void changeOnPeriodEndIsZeroNet() {
    // Change takes effect as the period ends: nothing left to prorate.
    assertThat(
            proration.proratedNetCents(
                START, END, END, Money.ofCents(3100, "USD"), Money.ofCents(6200, "USD")))
        .isZero();
  }

  @Test
  void changeOnPeriodStartChargesFullDifference() {
    assertThat(
            proration.proratedNetCents(
                START, END, START, Money.ofCents(3100, "USD"), Money.ofCents(6200, "USD")))
        .isEqualTo(3100);
  }

  @Test
  void downgradeToFreePlanProducesFullCreditForRemainder() {
    // Jan 16 leaves 16 of 31 days: credit 3100*16/31 = 1600.
    assertThat(
            proration.proratedNetCents(
                START,
                END,
                LocalDate.of(2026, 1, 16),
                Money.ofCents(3100, "USD"),
                Money.ofCents(0, "USD")))
        .isEqualTo(-1600);
  }

  @Test
  void cancelOnPeriodStartRefundsWholePeriod() {
    assertThat(proration.cancelCreditCents(START, END, START, Money.ofCents(3100, "USD")))
        .isEqualTo(3100);
  }

  @Test
  void cancelMidPeriodRefundsUnusedRemainderOnly() {
    assertThat(
            proration.cancelCreditCents(
                START, END, LocalDate.of(2026, 1, 16), Money.ofCents(3100, "USD")))
        .isEqualTo(1600);
  }

  @Test
  void cancelOnPeriodEndRefundsNothing() {
    assertThat(proration.cancelCreditCents(START, END, END, Money.ofCents(3100, "USD"))).isZero();
  }

  @Test
  void cancelOutsidePeriodIsRejected() {
    assertThatThrownBy(
            () ->
                proration.cancelCreditCents(
                    START, END, LocalDate.of(2026, 2, 5), Money.ofCents(3100, "USD")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void currencyMismatchIsRejectedNotSilentlyMixed() {
    assertThatThrownBy(
            () ->
                proration.proratedNetCents(
                    START,
                    END,
                    LocalDate.of(2026, 1, 16),
                    Money.ofCents(3100, "USD"),
                    Money.ofCents(6200, "EUR")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("currency mismatch");
  }

  @Test
  void leapYearFebruaryProrationUses29Days() {
    // Feb 2028 has 29 days; change Feb 15 leaves 15 days:
    // credit 2900*15/29 = 1500, charge 5800*15/29 = 3000, net 1500.
    assertThat(
            proration.proratedNetCents(
                LocalDate.of(2028, 2, 1),
                LocalDate.of(2028, 3, 1),
                LocalDate.of(2028, 2, 15),
                Money.ofCents(2900, "USD"),
                Money.ofCents(5800, "USD")))
        .isEqualTo(1500);
    // Same shape in non-leap Feb 2026 (28 days), change Feb 15 leaves 14:
    // cancel credit 2800*14/28 = 1400.
    assertThat(
            proration.cancelCreditCents(
                LocalDate.of(2026, 2, 1),
                LocalDate.of(2026, 3, 1),
                LocalDate.of(2026, 2, 15),
                Money.ofCents(2800, "USD")))
        .isEqualTo(1400);
  }
}
