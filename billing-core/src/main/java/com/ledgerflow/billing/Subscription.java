package com.ledgerflow.billing;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "subscriptions")
public class Subscription {
  @Id private String id = "sub_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);

  @Column(name = "customer_id", nullable = false)
  private String customerId;

  /** Tenant discriminator (shared-schema multi-tenancy, see ADR 0006). */
  @Column(name = "tenant_id", nullable = false)
  private String tenantId = "demo-tenant";

  @Column(name = "plan_code", nullable = false)
  private String planCode;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private SubscriptionStatus status = SubscriptionStatus.TRIALING;

  @Column(nullable = false)
  private int quantity = 1;

  @Column(name = "current_period_start", nullable = false)
  private LocalDate currentPeriodStart;

  @Column(name = "current_period_end", nullable = false)
  private LocalDate currentPeriodEnd;

  /**
   * Cancellation scheduled for the end of the current period. The subscription stays ACTIVE (and
   * billable) until then; this flag is not a status change, so a scheduled cancellation can still
   * be revoked by clearing the flag before the period ends.
   */
  @Column(name = "cancel_at_period_end", nullable = false)
  private boolean cancelAtPeriodEnd;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();

  @Version private long version; // optimistic locking: concurrent updates fail loudly, not silently

  protected Subscription() {}

  public Subscription(
      String customerId,
      String planCode,
      int quantity,
      LocalDate periodStart,
      LocalDate periodEnd) {
    if (quantity < 1) throw new IllegalArgumentException("quantity must be >= 1");
    this.customerId = customerId;
    this.planCode = planCode;
    this.quantity = quantity;
    this.currentPeriodStart = periodStart;
    this.currentPeriodEnd = periodEnd;
  }

  public void transitionTo(SubscriptionStatus target) {
    if (!status.canTransitionTo(target)) {
      throw new IllegalStateTransitionException(status, target);
    }
    this.status = target;
  }

  /** Schedule cancellation at period end; status stays unchanged. */
  public void scheduleCancellationAtPeriodEnd() {
    if (status == SubscriptionStatus.CANCELLED) {
      throw new IllegalStateTransitionException("cannot schedule cancellation: already CANCELLED");
    }
    this.cancelAtPeriodEnd = true;
  }

  public void revokeScheduledCancellation() {
    this.cancelAtPeriodEnd = false;
  }

  public boolean isCancelAtPeriodEnd() {
    return cancelAtPeriodEnd;
  }

  public String getId() {
    return id;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public String getTenantId() {
    return tenantId;
  }

  public void setTenantId(String tenantId) {
    this.tenantId = tenantId;
  }

  public String getCustomerId() {
    return customerId;
  }

  public String getPlanCode() {
    return planCode;
  }

  public SubscriptionStatus getStatus() {
    return status;
  }

  public int getQuantity() {
    return quantity;
  }

  public LocalDate getCurrentPeriodStart() {
    return currentPeriodStart;
  }

  public LocalDate getCurrentPeriodEnd() {
    return currentPeriodEnd;
  }

  public void setPlanCode(String planCode) {
    this.planCode = planCode;
  }

  public void setCurrentPeriodEnd(LocalDate end) {
    this.currentPeriodEnd = end;
  }
}
