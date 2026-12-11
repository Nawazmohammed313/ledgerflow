package com.ledgerflow.payments;

/** A charge request to a payment provider (PSP). Money is integer cents, never float. */
public record PaymentChargeRequest(
    String idempotencyKey,
    long amountCents,
    String currency,
    String invoiceId,
    String description,
    /** Demo-only scenario selector (see SimulatedPaymentProvider); null means "succeed". */
    String scenario) {
  public PaymentChargeRequest {
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      throw new IllegalArgumentException("charge needs an idempotency key");
    }
    if (amountCents <= 0) throw new IllegalArgumentException("charge amount must be positive");
    if (currency == null || currency.length() != 3) {
      throw new IllegalArgumentException("currency must be ISO 4217");
    }
  }
}
