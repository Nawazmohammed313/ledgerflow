package com.ledgerflow.payments;

/**
 * PSP decline / failure codes, named after the codes Stripe publishes for card declines (see
 * docs/real-world-model.md). The names are a taxonomy, not Stripe's API: no Stripe SDK is used and
 * no code is copied from Stripe. The classification (retryable vs not) is what matters — see {@link
 * PaymentFailureClassifier} — because misclassification is itself a correctness bug (Orpheus): a
 * permanent failure treated as retryable burns retries and can double-charge; a transient failure
 * treated as permanent strands the payment.
 */
public enum PaymentDeclineCode {
  /** Card reported lost: hard decline, never retry. */
  LOST_CARD,
  /** Card reported stolen: hard decline, never retry. */
  STOLEN_CARD,
  /** Wrong card number: hard decline, never retry. */
  INCORRECT_NUMBER,
  /** Card expired: hard decline, never retry. */
  EXPIRED_CARD,
  /** Wrong CVC: hard decline, never retry. */
  INVALID_CVC,
  /** Suspected fraud: hard decline, never retry without a new authorisation. */
  FRAUD_SUSPECTED,
  /** Generic issuer decline with no specific reason: soft, may succeed later. */
  CARD_DECLINED,
  /** Issuer refused without a reason code: soft, may succeed later. */
  DO_NOT_HONOR,
  /** Not enough funds: soft — the customer may top up, so retries are scheduled. */
  INSUFFICIENT_FUNDS,
  /** Issuer asks for authentication (3-D Secure): not a failure, needs customer action. */
  AUTHENTICATION_REQUIRED,
  /** PSP-side processing error: transient, retry. */
  PROCESSING_ERROR,
  /** PSP rate limit hit: transient, retry with backoff. */
  RATE_LIMITED,
  /** Network / timeout talking to the PSP: transient, retry after a status query. */
  NETWORK_TIMEOUT,
  /** The PSP returned something unrecognised: treat as transient, but never assume success. */
  UNKNOWN
}
