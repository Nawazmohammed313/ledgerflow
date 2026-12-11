package com.ledgerflow.billing;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/**
 * A Product is the thing being sold (e.g. "Pro"). It carries no price: a Product is priced through
 * one or more {@link Price} rows, so the same product can be sold monthly and annually at different
 * amounts. This is the Stripe Billing shape — Product → Price → Subscription — modelled from
 * Stripe's published Billing API docs, with original code only (see docs/real-world-model.md).
 */
@Entity
@Table(name = "products")
public class Product {
  @Id private String id = "prod_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);

  @Column(nullable = false)
  private String name;

  @Column private String description;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();

  protected Product() {}

  public Product(String name, String description) {
    if (name == null || name.isBlank()) throw new IllegalArgumentException("product needs a name");
    this.name = name;
    this.description = description;
  }

  public String getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public String getDescription() {
    return description;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }
}
