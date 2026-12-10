package com.ledgerflow.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/** Billing-date edges: month-end clamping, leap years, DST boundaries. */
class BillingDatesTest {

  @Test
  void january31MonthlyRenewsFebruary28InCommonYear() {
    assertThat(BillingDates.nextBillingDate(LocalDate.of(2026, 1, 31), Plan.BillingPeriod.MONTHLY))
        .isEqualTo(LocalDate.of(2026, 2, 28));
  }

  @Test
  void january31MonthlyRenewsFebruary29InLeapYear() {
    assertThat(BillingDates.nextBillingDate(LocalDate.of(2028, 1, 31), Plan.BillingPeriod.MONTHLY))
        .isEqualTo(LocalDate.of(2028, 2, 29));
  }

  @Test
  void leapDayAnnualRenewsFebruary28NextYear() {
    assertThat(BillingDates.nextBillingDate(LocalDate.of(2028, 2, 29), Plan.BillingPeriod.ANNUAL))
        .isEqualTo(LocalDate.of(2029, 2, 28));
  }

  @Test
  void december31MonthlyRollsToJanuary31() {
    assertThat(BillingDates.nextBillingDate(LocalDate.of(2026, 12, 31), Plan.BillingPeriod.MONTHLY))
        .isEqualTo(LocalDate.of(2027, 1, 31));
  }

  @Test
  void daysInPeriodSpansWholeMonths() {
    // Jan 1 -> Mar 1 2026 is 59 days; Period.getDays() would say 0.
    assertThat(BillingDates.daysInPeriod(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 3, 1)))
        .isEqualTo(59);
  }

  @Test
  void daysInPeriodRejectsEmptyPeriod() {
    assertThatThrownBy(
            () -> BillingDates.daysInPeriod(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void springForwardMidnightResolvesToFirstValidInstant() {
    // US DST 2026 starts Sun 8 Mar: 02:00 jumps to 03:00, midnight exists
    // but the day is 23 hours long. atStartOfDay must not throw.
    ZoneId newYork = ZoneId.of("America/New_York");
    assertThat(BillingDates.periodStartInstant(LocalDate.of(2026, 3, 8), newYork))
        .isEqualTo(Instant.parse("2026-03-08T05:00:00Z"));
    assertThat(BillingDates.isDstTransitionDay(LocalDate.of(2026, 3, 8), newYork)).isTrue();
    assertThat(BillingDates.isDstTransitionDay(LocalDate.of(2026, 3, 9), newYork)).isFalse();
  }

  @Test
  void fallBackDayIs25HoursButStillOneBillingDate() {
    ZoneId newYork = ZoneId.of("America/New_York");
    assertThat(BillingDates.isDstTransitionDay(LocalDate.of(2026, 11, 1), newYork)).isTrue();
    assertThat(BillingDates.periodStartInstant(LocalDate.of(2026, 11, 1), newYork))
        .isEqualTo(Instant.parse("2026-11-01T04:00:00Z"));
  }
}
