package com.ledgerflow.billing;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Billing-period calendar arithmetic.
 *
 * <p>All period boundaries are {@link LocalDate}s in the tenant's billing timezone; instants are
 * derived from them only at the edge, so a daylight-saving transition can never move a period
 * boundary by an hour or duplicate / skip a billing day.
 *
 * <p>Month-end rule (the one customers actually hit): {@code LocalDate.plusMonths} clamps — a
 * subscription starting 31 January renews 28 February in a common year (29 February in a leap
 * year), never 2/3 March. An annual subscription starting 29 February 2028 renews 28 February 2029.
 * This is deliberate and tested; it matches the common processor behaviour of "same day of month,
 * clamped".
 */
public final class BillingDates {

  private BillingDates() {}

  /** First day of the next period after {@code periodStart}. */
  public static LocalDate nextBillingDate(LocalDate periodStart, Plan.BillingPeriod period) {
    return switch (period) {
      case MONTHLY -> periodStart.plusMonths(1);
      case ANNUAL -> periodStart.plusYears(1);
    };
  }

  /** Whole days in the period {@code [periodStart, periodEnd)}. */
  public static long daysInPeriod(LocalDate periodStart, LocalDate periodEnd) {
    // ChronoUnit, not Period.getDays(): a 2-month period has a 0-day
    // Period part but 59-62 real days.
    long days = java.time.temporal.ChronoUnit.DAYS.between(periodStart, periodEnd);
    if (days <= 0) throw new IllegalArgumentException("period must be at least 1 day");
    return days;
  }

  /**
   * Start-of-day instant for a billing date in a zone. Uses {@link LocalDate#atStartOfDay(ZoneId)},
   * which resolves the spring-forward gap (a midnight that does not exist) to the first valid
   * instant instead of throwing or silently shifting a day.
   */
  public static Instant periodStartInstant(LocalDate date, ZoneId zone) {
    return date.atStartOfDay(zone).toInstant();
  }

  /** True when the date is a DST transition day in the given zone. */
  public static boolean isDstTransitionDay(LocalDate date, ZoneId zone) {
    ZonedDateTime start = date.atStartOfDay(zone);
    ZonedDateTime next = date.plusDays(1).atStartOfDay(zone);
    return !start.getOffset().equals(next.getOffset())
        || java.time.Duration.between(start, next).toHours() != 24;
  }
}
