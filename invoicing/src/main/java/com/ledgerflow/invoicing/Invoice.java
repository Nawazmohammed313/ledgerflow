package com.ledgerflow.invoicing;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "invoices")
public class Invoice {
  @Id private String id = "inv_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);

  @Column(name = "subscription_id", nullable = false)
  private String subscriptionId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private InvoiceStatus status = InvoiceStatus.DRAFT;

  @Column(name = "amount_cents", nullable = false)
  private long amountCents;

  /** Amount already paid against this invoice, in cents. Partial payments accumulate here. */
  @Column(name = "amount_paid_cents", nullable = false)
  private long amountPaidCents;

  @Column(nullable = false, length = 3)
  private String currency = "USD";

  @Column(name = "due_date")
  private LocalDate dueDate;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();

  protected Invoice() {}

  public Invoice(String subscriptionId, long amountCents, String currency, LocalDate dueDate) {
    this.subscriptionId = subscriptionId;
    this.amountCents = amountCents;
    this.currency = currency;
    this.dueDate = dueDate;
  }

  public void transitionTo(InvoiceStatus target) {
    if (!status.canTransitionTo(target)) {
      throw new IllegalStateException("Illegal invoice transition: " + status + " -> " + target);
    }
    if (target == InvoiceStatus.VOID && amountPaidCents > 0) {
      // Voiding a partially paid invoice would orphan the money
      // already collected. Refund it (ledger reversal) first, then void.
      throw new IllegalStateException(
          "cannot void an invoice with payments recorded (paid="
              + amountPaidCents
              + "); refund first");
    }
    this.status = target;
  }

  /**
   * Apply a payment against an OPEN invoice. Partial payments accumulate; the invoice becomes PAID
   * only when the cumulative amount reaches the full amount. Rules, all enforced here so no caller
   * can get them wrong:
   *
   * <ul>
   *   <li>currency must match the invoice — a EUR payment never settles a USD invoice, even for the
   *       same numeric amount;
   *   <li>amount must be positive — a zero or negative "payment" is not a payment (a zero-amount
   *       invoice is settled with {@code markPaid}, not with a payment);
   *   <li>overpayment is rejected — the excess is a credit/refund decision, never silently absorbed
   *       into the invoice;
   *   <li>only OPEN invoices accept payments — DRAFT, PAID and VOID reject, so a paid invoice can
   *       never be paid twice.
   * </ul>
   */
  public void recordPayment(long paymentCents, String paymentCurrency) {
    if (!currency.equals(paymentCurrency)) {
      throw new IllegalArgumentException(
          "payment currency mismatch: invoice is " + currency + ", payment is " + paymentCurrency);
    }
    if (paymentCents <= 0) {
      throw new IllegalArgumentException("payment amount must be positive");
    }
    if (status != InvoiceStatus.OPEN) {
      throw new IllegalStateException("payments only apply to OPEN invoices, not " + status);
    }
    if (paymentCents > getAmountDueCents()) {
      throw new IllegalArgumentException(
          "overpayment rejected: due=" + getAmountDueCents() + " payment=" + paymentCents);
    }
    this.amountPaidCents = Math.addExact(this.amountPaidCents, paymentCents);
    if (this.amountPaidCents == this.amountCents) {
      this.status = InvoiceStatus.PAID;
    }
  }

  public long getAmountPaidCents() {
    return amountPaidCents;
  }

  public long getAmountDueCents() {
    return amountCents - amountPaidCents;
  }

  public String getId() {
    return id;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public String getSubscriptionId() {
    return subscriptionId;
  }

  public InvoiceStatus getStatus() {
    return status;
  }

  public long getAmountCents() {
    return amountCents;
  }

  public String getCurrency() {
    return currency;
  }

  public LocalDate getDueDate() {
    return dueDate;
  }
}
