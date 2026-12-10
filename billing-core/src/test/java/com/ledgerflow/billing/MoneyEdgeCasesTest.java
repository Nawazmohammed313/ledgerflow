package com.ledgerflow.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Money edges: negative-amount rounding, currency checks, overflow. */
class MoneyEdgeCasesTest {

  @Test
  void negativeProrationRoundsHalfUpAwayFromZero() {
    // -101 cents * 1/2 = -50.5 -> -51 (old code truncated to -50).
    assertThat(Money.ofCents(-101, "USD").prorate(1, 2).amountCents()).isEqualTo(-51);
    assertThat(Money.ofCents(-100, "USD").prorate(1, 2).amountCents()).isEqualTo(-50);
    assertThat(Money.ofCents(-1, "USD").prorate(1, 2).amountCents()).isEqualTo(-1);
  }

  @Test
  void positiveProrationStillRoundsHalfUp() {
    assertThat(Money.ofCents(101, "USD").prorate(1, 2).amountCents()).isEqualTo(51);
    assertThat(Money.ofCents(1, "USD").prorate(1, 2).amountCents()).isEqualTo(1);
  }

  @Test
  void negativeNumeratorIsRejected() {
    assertThatThrownBy(() -> Money.ofCents(1000, "USD").prorate(-1, 2))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void zeroDenominatorIsRejected() {
    assertThatThrownBy(() -> Money.ofCents(1000, "USD").prorate(1, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void subtractRejectsCurrencyMismatch() {
    assertThatThrownBy(() -> Money.ofCents(1000, "USD").subtract(Money.ofCents(1000, "EUR")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void subtractAndNegate() {
    assertThat(Money.ofCents(1000, "USD").subtract(Money.ofCents(400, "USD")).amountCents())
        .isEqualTo(600);
    assertThat(Money.ofCents(1000, "USD").negate().amountCents()).isEqualTo(-1000);
    assertThat(Money.zero("USD").isZero()).isTrue();
    assertThat(Money.ofCents(-5, "USD").isNegative()).isTrue();
  }

  @Test
  void overflowThrowsInsteadOfWrapping() {
    assertThatThrownBy(() -> Money.ofCents(Long.MAX_VALUE, "USD").add(Money.ofCents(1, "USD")))
        .isInstanceOf(ArithmeticException.class);
    assertThatThrownBy(() -> Money.ofCents(Long.MAX_VALUE, "USD").multiply(2))
        .isInstanceOf(ArithmeticException.class);
  }
}
