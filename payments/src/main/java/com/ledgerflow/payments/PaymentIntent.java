package com.ledgerflow.payments;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * One attempt to collect money for an invoice, modelled on Stripe's PaymentIntent. The intent is
 * the durable record of the charge: its status is the server-side state machine, its idempotency
 * key is what makes a retried charge land exactly once, and its failure code + kind is what dunning
 * decides on. Money is integer cents, never float.
 *
 * <p>An intent is created in {@code REQUIRES_CONFIRMATION} by the Orpheus Pre-RPC phase and moved
 * by the Post-RPC phase; the RPC phase itself never touches this row (see {@link
 * OrpheusPaymentExecutor}).
 */
@Entity
@Table(name = "payment_intents")
public class PaymentIntent {
  @Id private String id = "pi_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);

  @Column(name = "invoice_id", nullable = false)
  private String invoiceId;

  @Column(name = "subscription_id")
  private String subscriptionId;

  @Column(name = "amount_cents", nullable = false)
  private long amountCents;

  @Column(nullable = false, length = 3)
  private String currency = "USD";

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private PaymentIntentStatus status = PaymentIntentStatus.REQUIRES_CONFIRMATION;

  /** Idempotency key supplied by the caller (or generated), scoped to the charge. */
  @Column(name = "idempotency_key", nullable = false)
  private String idempotencyKey;

  /** PSP-side reference for the charge (e.g. a charge id), once the PSP has one. */
  @Column(name = "provider_reference")
  private String providerReference;

  @Enumerated(EnumType.STRING)
  @Column(name = "failure_code")
  private PaymentDeclineCode failureCode;

  @Enumerated(EnumType.STRING)
  @Column(name = "failure_kind")
  private PaymentFailureClassifier.FailureKind failureKind;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt = Instant.now();

  protected PaymentIntent() {}

  public PaymentIntent(
      String invoiceId,
      String subscriptionId,
      long amountCents,
      String currency,
      String idempotencyKey) {
    if (amountCents <= 0) throw new IllegalArgumentException("charge amount must be positive");
    if (currency == null || currency.length() != 3)
      throw new IllegalArgumentException("currency must be ISO 4217");
    this.invoiceId = invoiceId;
    this.subscriptionId = subscriptionId;
    this.amountCents = amountCents;
    this.currency = currency;
    this.idempotencyKey = idempotencyKey;
  }

  public void transitionTo(PaymentIntentStatus target) {
    if (!status.canTransitionTo(target)) {
      throw new IllegalStateException(
          "Illegal payment intent transition: " + status + " -> " + target);
    }
    this.status = target;
    this.updatedAt = Instant.now();
  }

  /** A failed attempt returns to REQUIRES_PAYMENT_METHOD — there is no terminal FAILED state. */
  public void recordFailure(PaymentDeclineCode code) {
    this.failureCode = code;
    this.failureKind = PaymentFailureClassifier.classify(code);
    this.updatedAt = Instant.now();
    transitionTo(PaymentIntentStatus.REQUIRES_PAYMENT_METHOD);
  }

  public String getId() {
    return id;
  }

  public String getInvoiceId() {
    return invoiceId;
  }

  public String getSubscriptionId() {
    return subscriptionId;
  }

  public long getAmountCents() {
    return amountCents;
  }

  public String getCurrency() {
    return currency;
  }

  public PaymentIntentStatus getStatus() {
    return status;
  }

  public String getIdempotencyKey() {
    return idempotencyKey;
  }

  public String getProviderReference() {
    return providerReference;
  }

  public void setProviderReference(String providerReference) {
    this.providerReference = providerReference;
  }

  public PaymentDeclineCode getFailureCode() {
    return failureCode;
  }

  public PaymentFailureClassifier.FailureKind getFailureKind() {
    return failureKind;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }
}
