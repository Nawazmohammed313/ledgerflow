package com.ledgerflow.billing;

import java.util.EnumSet;
import java.util.Set;

/** Explicit subscription state machine. Allowed transitions live here, nowhere else. */
public enum SubscriptionStatus {
  TRIALING,
  ACTIVE,
  PAST_DUE,
  CANCELLED;

  public Set<SubscriptionStatus> allowedTransitions() {
    return switch (this) {
      case TRIALING -> EnumSet.of(ACTIVE, CANCELLED);
      case ACTIVE -> EnumSet.of(PAST_DUE, CANCELLED);
      case PAST_DUE -> EnumSet.of(ACTIVE, CANCELLED);
      case CANCELLED -> EnumSet.noneOf(SubscriptionStatus.class);
    };
  }

  public boolean canTransitionTo(SubscriptionStatus target) {
    return allowedTransitions().contains(target);
  }
}
