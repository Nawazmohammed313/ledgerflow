package com.ledgerflow.billing;

public class IllegalStateTransitionException extends IllegalStateException {
  public IllegalStateTransitionException(SubscriptionStatus from, SubscriptionStatus to) {
    super("Illegal subscription transition: " + from + " -> " + to);
  }

  public IllegalStateTransitionException(String message) {
    super(message);
  }
}
