package com.ledgerflow.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class SubscriptionStateMachineTest {
  private Subscription sub() {
    return new Subscription(
        "cust_demo_001", "PRO_MONTHLY", 1, LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 1));
  }

  @Test
  void trialingCanActivate() {
    Subscription s = sub();
    s.transitionTo(SubscriptionStatus.ACTIVE);
    assertThat(s.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
  }

  @Test
  void cancelledIsTerminal() {
    Subscription s = sub();
    s.transitionTo(SubscriptionStatus.CANCELLED);
    assertThatThrownBy(() -> s.transitionTo(SubscriptionStatus.ACTIVE))
        .isInstanceOf(IllegalStateTransitionException.class);
  }

  @Test
  void activeCannotGoBackToTrialing() {
    Subscription s = sub();
    s.transitionTo(SubscriptionStatus.ACTIVE);
    assertThatThrownBy(() -> s.transitionTo(SubscriptionStatus.TRIALING))
        .isInstanceOf(IllegalStateTransitionException.class);
  }
}
