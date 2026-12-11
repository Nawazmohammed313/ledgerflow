package com.ledgerflow.billing;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "plans")
public class Plan {
  @Id
  @Column(name = "code", nullable = false)
  private String code;

  @Column(nullable = false)
  private String name;

  /** Price per billing period, in integer cents. */
  @Column(name = "amount_cents", nullable = false)
  private long amountCents;

  @Column(nullable = false, length = 3)
  private String currency = "USD";

  @Enumerated(EnumType.STRING)
  @Column(name = "billing_period", nullable = false)
  private BillingPeriod billingPeriod;

  /**
   * The Price a new subscription on this plan is sold at (Product → Price → Subscription, ADR
   * 0016). Nullable for plans created before the catalog existed; {@link
   * SubscriptionService#create} leaves the subscription's price unset when it is null.
   */
  @Column(name = "default_price_id")
  private String defaultPriceId;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();

  protected Plan() {}

  public Plan(
      String code, String name, long amountCents, String currency, BillingPeriod billingPeriod) {
    this.code = code;
    this.name = name;
    this.amountCents = amountCents;
    this.currency = currency;
    this.billingPeriod = billingPeriod;
  }

  public String getCode() {
    return code;
  }

  public String getName() {
    return name;
  }

  public long getAmountCents() {
    return amountCents;
  }

  public String getCurrency() {
    return currency;
  }

  public BillingPeriod getBillingPeriod() {
    return billingPeriod;
  }

  public String getDefaultPriceId() {
    return defaultPriceId;
  }

  public void setDefaultPriceId(String defaultPriceId) {
    this.defaultPriceId = defaultPriceId;
  }

  public Money price() {
    return Money.ofCents(amountCents, currency);
  }

  public enum BillingPeriod {
    MONTHLY,
    ANNUAL
  }
}
