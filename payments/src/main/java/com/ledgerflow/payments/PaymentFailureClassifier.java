package com.ledgerflow.payments;

/**
 * Retryable vs non-retryable failure classification (Orpheus rule, Stripe Smart Retries rule). Pure
 * logic, no I/O — the single place that decides whether a failed charge may be retried.
 *
 * <ul>
 *   <li><b>Non-retryable (hard declines):</b> lost/stolen card, incorrect number, expired card,
 *       invalid CVC, suspected fraud. No retry can succeed; Stripe's Smart Retries does not retry
 *       these, and neither do we.
 *   <li><b>Retryable (soft / transient):</b> generic declines, do-not-honor, insufficient funds,
 *       processing errors, rate limits, network timeouts. These go through the bounded dunning
 *       schedule ({@code com.ledgerflow.billing.DunningPolicy}).
 *   <li><b>Not a failure:</b> {@code AUTHENTICATION_REQUIRED} moves the PaymentIntent to {@code
 *       REQUIRES_ACTION} instead of failing it.
 * </ul>
 */
public final class PaymentFailureClassifier {
  private PaymentFailureClassifier() {}

  public enum FailureKind {
    RETRYABLE,
    NON_RETRYABLE
  }

  /** True when this decline must never be retried with the same payment method. */
  public static boolean isHardDecline(PaymentDeclineCode code) {
    return switch (code) {
      case LOST_CARD, STOLEN_CARD, INCORRECT_NUMBER, EXPIRED_CARD, INVALID_CVC, FRAUD_SUSPECTED ->
          true;
      default -> false;
    };
  }

  public static FailureKind classify(PaymentDeclineCode code) {
    if (code == PaymentDeclineCode.AUTHENTICATION_REQUIRED) {
      throw new IllegalArgumentException(
          "AUTHENTICATION_REQUIRED is not a failure: it needs customer action, not a retry"
              + " decision");
    }
    return isHardDecline(code) ? FailureKind.NON_RETRYABLE : FailureKind.RETRYABLE;
  }
}
