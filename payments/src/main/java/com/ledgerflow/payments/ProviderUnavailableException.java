package com.ledgerflow.payments;

/**
 * Transient PSP failure: the provider could not be reached, timed out, or answered 5xx /
 * rate-limited. The outcome of the charge is <i>unknown</i> — it may have gone through — so the
 * caller must do an idempotent status query before retrying, never a blind second charge. This is
 * the retryable side of the Orpheus classification; a business decline is not an exception (see
 * {@link PaymentProviderResult}).
 */
public class ProviderUnavailableException extends RuntimeException {
  public ProviderUnavailableException(String message) {
    super(message);
  }

  public ProviderUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
