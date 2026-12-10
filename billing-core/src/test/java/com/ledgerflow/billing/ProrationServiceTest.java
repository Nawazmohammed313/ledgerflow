package com.ledgerflow.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Proration: cent-exact, month boundaries, leap year. */
class ProrationServiceTest {
  private final ProrationService proration = new ProrationService();

  @Test
  void midMonthUpgradeChargesOnlyRemainingDays() {
    // Jan has 31 days; change on Jan 16 leaves 16 days (Jan 16..31).
    long net =
        proration.proratedNetCents(
            LocalDate.of(2026, 1, 1),
            LocalDate.of(2026, 2, 1),
            LocalDate.of(2026, 1, 16),
            Money.ofCents(3100, "USD"),
            Money.ofCents(6200, "USD"));
    // credit 3100*16/31 = 1600, charge 6200*16/31 = 3200, net = 1600
    assertThat(net).isEqualTo(1600);
  }

  @Test
  void downgradeProducesCredit() {
    long net =
        proration.proratedNetCents(
            LocalDate.of(2026, 1, 1),
            LocalDate.of(2026, 2, 1),
            LocalDate.of(2026, 1, 16),
            Money.ofCents(6200, "USD"),
            Money.ofCents(3100, "USD"));
    assertThat(net).isEqualTo(-1600);
  }

  @Test
  void leapYearFebruaryHas29Days() {
    long net =
        proration.proratedNetCents(
            LocalDate.of(2028, 2, 1),
            LocalDate.of(2028, 3, 1),
            LocalDate.of(2028, 2, 15),
            Money.ofCents(2900, "USD"),
            Money.ofCents(5800, "USD"));
    // 15 days remain of 29: credit 1500, charge 3000, net 1500
    assertThat(net).isEqualTo(1500);
  }

  @Test
  void changeOutsidePeriodIsRejected() {
    assertThatThrownBy(
            () ->
                proration.proratedNetCents(
                    LocalDate.of(2026, 1, 1),
                    LocalDate.of(2026, 2, 1),
                    LocalDate.of(2026, 2, 5),
                    Money.ofCents(1000, "USD"),
                    Money.ofCents(2000, "USD")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void samePlanChangeIsZero() {
    long net =
        proration.proratedNetCents(
            LocalDate.of(2026, 1, 1),
            LocalDate.of(2026, 2, 1),
            LocalDate.of(2026, 1, 10),
            Money.ofCents(4999, "USD"),
            Money.ofCents(4999, "USD"));
    assertThat(net).isZero();
  }
}
