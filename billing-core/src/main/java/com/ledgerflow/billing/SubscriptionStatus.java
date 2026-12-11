package com.ledgerflow.billing;

import java.util.EnumSet;
import java.util.Set;

/**
 * Explicit subscription state machine, modelled on Stripe Billing's published subscription
 * lifecycle (see docs/real-world-model.md). Allowed transitions live here, nowhere else.
 *
 * <ul>
 *   <li>{@code TRIALING} — free trial, no payment collected yet.
 *   <li>{@code INCOMPLETE} — created, but the first payment failed. Stripe gives the customer a
 *       window (23 hours in Stripe's docs) to complete payment, then the subscription becomes
 *       {@code INCOMPLETE_EXPIRED}. There is no renewal job in this codebase yet, so the expiry
 *       transition exists but nothing schedules it — see ADR 0016.
 *   <li>{@code ACTIVE} — paid up, entitled.
 *   <li>{@code PAST_DUE} — a renewal payment failed; retries are still scheduled (see {@link
 *       DunningPolicy}).
 *   <li>{@code UNPAID} — retries exhausted and the configured terminal outcome is "unpaid": draft
 *       invoices are still generated but no payment attempts are made.
 *   <li>{@code PAUSED} — billing paused by the customer/operator; no charges while paused.
 *   <li>{@code CANCELLED} / {@code INCOMPLETE_EXPIRED} — terminal. A new subscription is needed to
 *       start again.
 * </ul>
 */
public enum SubscriptionStatus {
  TRIALING,
  INCOMPLETE,
  INCOMPLETE_EXPIRED,
  ACTIVE,
  PAST_DUE,
  UNPAID,
  PAUSED,
  CANCELLED;

  public Set<SubscriptionStatus> allowedTransitions() {
    return switch (this) {
      case TRIALING -> EnumSet.of(INCOMPLETE, ACTIVE, PAST_DUE, CANCELLED);
      case INCOMPLETE -> EnumSet.of(ACTIVE, INCOMPLETE_EXPIRED, CANCELLED);
      case INCOMPLETE_EXPIRED -> EnumSet.noneOf(SubscriptionStatus.class);
      case ACTIVE -> EnumSet.of(PAST_DUE, PAUSED, CANCELLED);
      case PAST_DUE -> EnumSet.of(ACTIVE, UNPAID, PAUSED, CANCELLED);
      case UNPAID -> EnumSet.of(ACTIVE, CANCELLED);
      case PAUSED -> EnumSet.of(ACTIVE, CANCELLED);
      case CANCELLED -> EnumSet.noneOf(SubscriptionStatus.class);
    };
  }

  public boolean canTransitionTo(SubscriptionStatus target) {
    return allowedTransitions().contains(target);
  }

  /** True for the two terminal states: no transition out is legal. */
  public boolean isTerminal() {
    return this == CANCELLED || this == INCOMPLETE_EXPIRED;
  }
}
