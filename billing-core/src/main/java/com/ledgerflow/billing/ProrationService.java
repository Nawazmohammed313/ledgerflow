package com.ledgerflow.billing;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Service;

/**
 * Cent-exact proration for mid-cycle plan changes.
 *
 * <p>Credit for the unused remainder of the old plan + charge for the remainder of the new plan,
 * both computed on whole days remaining in the period. Rounding is half-up to the cent (see {@link
 * Money#prorate}).
 */
@Service
public class ProrationService {

  /**
   * @param periodStart first day of the current billing period (inclusive)
   * @param periodEnd first day of the next period (exclusive)
   * @param changeDate date the change takes effect
   * @param oldPrice old plan price for the full period
   * @param newPrice new plan price for the full period
   * @return net amount owed in cents (positive = charge, negative = credit)
   */
  public long proratedNetCents(
      LocalDate periodStart,
      LocalDate periodEnd,
      LocalDate changeDate,
      Money oldPrice,
      Money newPrice) {
    requireSameCurrency(oldPrice, newPrice);
    long totalDays = ChronoUnit.DAYS.between(periodStart, periodEnd);
    if (totalDays <= 0) throw new IllegalArgumentException("period must be at least 1 day");
    if (changeDate.isBefore(periodStart) || changeDate.isAfter(periodEnd)) {
      throw new IllegalArgumentException("changeDate must be inside the current period");
    }
    long remainingDays = ChronoUnit.DAYS.between(changeDate, periodEnd);
    long unusedCredit = oldPrice.prorate(remainingDays, totalDays).amountCents();
    long newCharge = newPrice.prorate(remainingDays, totalDays).amountCents();
    return newCharge - unusedCredit;
  }

  /**
   * Credit owed when a subscription is cancelled mid-period: the unused remainder of the current
   * plan, in cents. Cancelling on the period start refunds the whole period; cancelling on the
   * period end (the last day has already been used) refunds nothing. The credit is a ledger credit,
   * never a negative charge — the caller posts it as a reversal / credit, it is not netted silently
   * against a future invoice.
   */
  public long cancelCreditCents(
      LocalDate periodStart, LocalDate periodEnd, LocalDate cancelDate, Money price) {
    long totalDays = ChronoUnit.DAYS.between(periodStart, periodEnd);
    if (totalDays <= 0) throw new IllegalArgumentException("period must be at least 1 day");
    if (cancelDate.isBefore(periodStart) || cancelDate.isAfter(periodEnd)) {
      throw new IllegalArgumentException("cancelDate must be inside the current period");
    }
    long remainingDays = ChronoUnit.DAYS.between(cancelDate, periodEnd);
    return price.prorate(remainingDays, totalDays).amountCents();
  }

  private void requireSameCurrency(Money oldPrice, Money newPrice) {
    if (!oldPrice.currency().equals(newPrice.currency())) {
      throw new IllegalArgumentException(
          "proration currency mismatch: " + oldPrice.currency() + " vs " + newPrice.currency());
    }
  }
}
