package com.ledgerflow.reconciliation;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "bank_transactions")
public class BankTransaction {
  @Id private String id;

  @Column(nullable = false)
  private String reference; // bank-provided reference; may be truncated or missing

  @Column(name = "amount_cents", nullable = false)
  private long amountCents;

  @Column(nullable = false, length = 3)
  private String currency = "USD";

  @Column(name = "value_date", nullable = false)
  private LocalDate valueDate;

  @Column(name = "payee_name")
  private String payeeName;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private MatchStatus status = MatchStatus.PENDING;

  @Column(name = "matched_invoice_id")
  private String matchedInvoiceId;

  @Column(name = "match_score")
  private Double matchScore;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();

  protected BankTransaction() {}

  public BankTransaction(
      String id,
      String reference,
      long amountCents,
      String currency,
      LocalDate valueDate,
      String payeeName) {
    this.id = id;
    this.reference = reference;
    this.amountCents = amountCents;
    this.currency = currency;
    this.valueDate = valueDate;
    this.payeeName = payeeName;
  }

  public enum MatchStatus {
    PENDING,
    MATCHED,
    EXCEPTION
  }

  public String getId() {
    return id;
  }

  public String getReference() {
    return reference;
  }

  public long getAmountCents() {
    return amountCents;
  }

  public String getCurrency() {
    return currency;
  }

  public LocalDate getValueDate() {
    return valueDate;
  }

  public String getPayeeName() {
    return payeeName;
  }

  public MatchStatus getStatus() {
    return status;
  }

  public String getMatchedInvoiceId() {
    return matchedInvoiceId;
  }

  public Double getMatchScore() {
    return matchScore;
  }

  public void markMatched(String invoiceId, double score) {
    this.status = MatchStatus.MATCHED;
    this.matchedInvoiceId = invoiceId;
    this.matchScore = score;
  }

  public void markException() {
    this.status = MatchStatus.EXCEPTION;
  }
}
