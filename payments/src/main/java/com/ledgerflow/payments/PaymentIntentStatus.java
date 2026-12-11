package com.ledgerflow.payments;

import java.util.EnumSet;
import java.util.Set;

/**
 * Server-side payment state machine, modelled on Stripe's PaymentIntents lifecycle as published in
 * Stripe's "payments APIs: the first 10 years" post and the PaymentIntents docs (see
 * docs/real-world-model.md). Allowed transitions live here, nowhere else.
 *
 * <p>There is deliberately <b>no terminal FAILED state</b>: a failed attempt returns to {@code
 * REQUIRES_PAYMENT_METHOD} so another payment method can be tried — that is Stripe's design, and it
 * is why a failed charge is never a dead end for the customer. {@code CANCELED} is the only
 * terminal state besides {@code SUCCEEDED}.
 */
public enum PaymentIntentStatus {
  REQUIRES_PAYMENT_METHOD,
  REQUIRES_CONFIRMATION,
  REQUIRES_ACTION,
  PROCESSING,
  SUCCEEDED,
  CANCELED;

  public Set<PaymentIntentStatus> allowedTransitions() {
    return switch (this) {
      case REQUIRES_PAYMENT_METHOD -> EnumSet.of(REQUIRES_CONFIRMATION, CANCELED);
        // A failed confirmation/auth returns to REQUIRES_PAYMENT_METHOD so another
        // payment method can be tried — there is no terminal FAILED state.
      case REQUIRES_CONFIRMATION ->
          EnumSet.of(REQUIRES_PAYMENT_METHOD, REQUIRES_ACTION, PROCESSING, SUCCEEDED, CANCELED);
      case REQUIRES_ACTION ->
          EnumSet.of(
              REQUIRES_PAYMENT_METHOD, REQUIRES_CONFIRMATION, PROCESSING, SUCCEEDED, CANCELED);
      case PROCESSING -> EnumSet.of(SUCCEEDED, REQUIRES_PAYMENT_METHOD, CANCELED);
      case SUCCEEDED, CANCELED -> EnumSet.noneOf(PaymentIntentStatus.class);
    };
  }

  public boolean canTransitionTo(PaymentIntentStatus target) {
    return allowedTransitions().contains(target);
  }

  public boolean isTerminal() {
    return this == SUCCEEDED || this == CANCELED;
  }
}
