package com.ledgerflow.billing;

/**
 * What happens to a subscription once dunning retries are exhausted. A setting, not a default
 * Stripe picks for you — Stripe leaves this to the merchant's Dashboard settings, and so do we.
 */
public enum DunningTerminalOutcome {
  /** Stay PAST_DUE indefinitely; an operator decides. */
  REMAIN_PAST_DUE,
  /** Cancel the subscription. */
  CANCEL,
  /** Move to UNPAID: draft invoices continue, but no payment attempts are made. */
  MARK_UNPAID,
  /** Pause billing until resumed. */
  PAUSE
}
