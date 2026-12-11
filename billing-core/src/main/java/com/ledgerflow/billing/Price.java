package com.ledgerflow.billing;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * A Price is the billable unit of a {@link Product}: an amount in integer cents, a currency, and a
 * billing interval. A Subscription points at a Price, not at a Product and not at a bare amount, so
 * a price change is a new Price row — never an edit of the amount an existing subscription was sold
 * at. Money is integer cents, never float (see {@link Money}).
 */
@Entity
@Table(name = "prices")
public class Price {
  @Id private String id = "price_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);

  @Column(name = "product_id", nullable = false)
  private String productId;

  /** Price per billing period, in integer cents. */
  @Column(name = "amount_cents", nullable = false)
  private long amountCents;

  @Column(nullable = false, length = 3)
  private String currency = "USD";

  @Enumerated(EnumType.STRING)
  @Column(name = "billing_interval", nullable = false)
  private Interval interval;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();

  protected Price() {}

  public Price(String productId, long amountCents, String currency, Interval interval) {
    if (productId == null || productId.isBlank())
      throw new IllegalArgumentException("price needs a product");
    if (amountCents < 0) throw new IllegalArgumentException("price amount must be >= 0");
    if (currency == null || currency.length() != 3)
      throw new IllegalArgumentException("currency must be ISO 4217");
    this.productId = productId;
    this.amountCents = amountCents;
    this.currency = currency;
    this.interval = interval;
  }

  public String getId() {
    return id;
  }

  public String getProductId() {
    return productId;
  }

  public long getAmountCents() {
    return amountCents;
  }

  public String getCurrency() {
    return currency;
  }

  public Interval getInterval() {
    return interval;
  }

  public Money amount() {
    return Money.ofCents(amountCents, currency);
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public enum Interval {
    MONTHLY,
    ANNUAL
  }
}
