package com.ledgerflow.billing;

import java.util.Objects;

/** Money as integer cents. Never use float/double for money. */
public record Money(long amountCents, String currency) {
  public Money {
    Objects.requireNonNull(currency, "currency");
    if (currency.length() != 3) throw new IllegalArgumentException("currency must be ISO 4217");
  }

  public static Money ofCents(long cents, String currency) {
    return new Money(cents, currency);
  }

  public static Money zero(String currency) {
    return new Money(0, currency);
  }

  public Money add(Money other) {
    requireSameCurrency(other);
    return new Money(Math.addExact(amountCents, other.amountCents), currency);
  }

  public Money multiply(int quantity) {
    return new Money(Math.multiplyExact(amountCents, quantity), currency);
  }

  public Money subtract(Money other) {
    requireSameCurrency(other);
    return new Money(Math.subtractExact(amountCents, other.amountCents), currency);
  }

  public Money negate() {
    return new Money(Math.negateExact(amountCents), currency);
  }

  public boolean isZero() {
    return amountCents == 0;
  }

  public boolean isNegative() {
    return amountCents < 0;
  }

  /**
   * Prorate by a fraction numerator/denominator, rounding half-up to the cent. Negative amounts
   * round half-up away from zero, symmetrically with positive ones: prorating -101 cents by 1/2
   * gives -51, not -50 (the old formula truncated toward zero for negatives). The fraction itself
   * is never negative; a negative fraction is a caller error, not a discount.
   */
  public Money prorate(long numerator, long denominator) {
    if (denominator <= 0) throw new IllegalArgumentException("denominator must be positive");
    if (numerator < 0) throw new IllegalArgumentException("numerator must be >= 0");
    if (amountCents < 0) {
      return new Money(
          -proratePositive(Math.negateExact(amountCents), numerator, denominator), currency);
    }
    return new Money(proratePositive(amountCents, numerator, denominator), currency);
  }

  private static long proratePositive(long amountCents, long numerator, long denominator) {
    long scaled = Math.multiplyExact(amountCents, numerator);
    return (scaled + denominator / 2) / denominator; // half-up for non-negative amounts
  }

  private void requireSameCurrency(Money other) {
    if (!currency.equals(other.currency)) {
      throw new IllegalArgumentException(
          "currency mismatch: " + currency + " vs " + other.currency);
    }
  }
}
