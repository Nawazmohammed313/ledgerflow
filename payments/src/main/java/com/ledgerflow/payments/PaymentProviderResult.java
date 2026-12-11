package com.ledgerflow.payments;

/**
 * The outcome of one PSP call. Exactly one of the three shapes applies: succeeded (money moved, the
 * PSP has a reference), requires-action (the customer must authenticate — 3-D Secure — and the
 * intent waits in REQUIRES_ACTION), or failed with a decline code.
 */
public record PaymentProviderResult(
    Outcome outcome, String providerReference, PaymentDeclineCode declineCode) {
  public enum Outcome {
    SUCCEEDED,
    REQUIRES_ACTION,
    FAILED
  }

  public static PaymentProviderResult succeeded(String providerReference) {
    return new PaymentProviderResult(Outcome.SUCCEEDED, providerReference, null);
  }

  public static PaymentProviderResult requiresAction(String providerReference) {
    return new PaymentProviderResult(Outcome.REQUIRES_ACTION, providerReference, null);
  }

  public static PaymentProviderResult failed(PaymentDeclineCode declineCode) {
    if (declineCode == PaymentDeclineCode.AUTHENTICATION_REQUIRED) {
      throw new IllegalArgumentException(
          "AUTHENTICATION_REQUIRED is a REQUIRES_ACTION outcome, not a failure");
    }
    return new PaymentProviderResult(Outcome.FAILED, null, declineCode);
  }
}
