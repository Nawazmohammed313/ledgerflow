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

  /**
   * The Price this subscription was sold at (Product → Price → Subscription, see ADR 0016).
   * Nullable for rows created before the catalog existed; new subscriptions always set it from the
   * plan's default price. A price change is a new Price row, never an edit of this value's amount.
   */
  @Column(name = "price_id")
  private String priceId;

  /**
   * Plan change deferred to the next renewal ({@link ProrationBehavior#NEXT_CYCLE}). Null unless a
   * deferred change is pending; the renewal job applies it (that job does not exist yet, see ADR
   * 0016).
   */
  @Column(name = "pending_plan_code")
  private String pendingPlanCode;

  /**
   * Consecutive failed payment attempts, for dunning ({@link DunningPolicy}). Reset to 0 on any
   * successful payment. A hard decline exhausts retries immediately regardless of this count.
   */
  @Column(name = "failed_payment_attempts", nullable = false)
  private int failedPaymentAttempts;

  /** When the next dunning retry is due, or null when no retry is scheduled. */
  @Column(name = "next_retry_at")
  private Instant nextRetryAt;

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

  /**
   * Record one failed payment attempt and apply the dunning decision. Callers pass the decision
   * from {@link DunningPolicy}; this method only applies it, so the policy stays unit-testable
   * without an entity. A hard-decline decision arrives already exhausted (no retry scheduled).
   */
  public void applyDunningDecision(DunningPolicy.DunningDecision decision) {
    this.failedPaymentAttempts = Math.addExact(this.failedPaymentAttempts, 1);
    if (decision.shouldRetry()) {
      this.nextRetryAt = decision.nextRetryAt();
      if (status == SubscriptionStatus.TRIALING) {
        // First payment failed before activation: INCOMPLETE, not PAST_DUE.
        transitionTo(SubscriptionStatus.INCOMPLETE);
      } else if (status == SubscriptionStatus.ACTIVE) {
        transitionTo(SubscriptionStatus.PAST_DUE);
      }
      // INCOMPLETE and PAST_DUE stay where they are; the attempt count
      // and nextRetryAt are the state that matters.
    } else {
      this.nextRetryAt = null;
      applyTerminalOutcome(decision.terminalOutcome());
    }
  }

  private void applyTerminalOutcome(DunningTerminalOutcome outcome) {
    // INCOMPLETE has only three exits (ACTIVE, INCOMPLETE_EXPIRED, CANCELLED): an exhausted
    // first payment expires it, whatever the configured outcome for renewals is.
    if (status == SubscriptionStatus.INCOMPLETE || status == SubscriptionStatus.TRIALING) {
      if (outcome == DunningTerminalOutcome.CANCEL) {
        transitionTo(SubscriptionStatus.CANCELLED);
      } else {
        transitionTo(SubscriptionStatus.INCOMPLETE_EXPIRED);
      }
      return;
    }
    switch (outcome) {
      case REMAIN_PAST_DUE -> {
        // Retries are over; the subscription is past due, not active.
        // (PAST_DUE stays; ACTIVE moves to PAST_DUE.)
        if (status == SubscriptionStatus.ACTIVE) {
          transitionTo(SubscriptionStatus.PAST_DUE);
        }
      }
      case CANCEL -> transitionTo(SubscriptionStatus.CANCELLED);
      case MARK_UNPAID -> {
        // UNPAID is only reachable from PAST_DUE: an ACTIVE subscription
        // goes past due first, then unpaid. Routing through PAST_DUE here
        // keeps the state machine strict instead of adding an
        // ACTIVE -> UNPAID shortcut.
        if (status == SubscriptionStatus.ACTIVE) {
          transitionTo(SubscriptionStatus.PAST_DUE);
        }
        transitionTo(SubscriptionStatus.UNPAID);
      }
      case PAUSE -> transitionTo(SubscriptionStatus.PAUSED);
    }
  }

  /** A payment succeeded: clear the dunning state and restore entitlement. */
  public void recordSuccessfulPayment() {
    this.failedPaymentAttempts = 0;
    this.nextRetryAt = null;
    if (status == SubscriptionStatus.PAST_DUE
        || status == SubscriptionStatus.UNPAID
        || status == SubscriptionStatus.INCOMPLETE) {
      transitionTo(SubscriptionStatus.ACTIVE);
    }
  }

  public String getPriceId() {
    return priceId;
  }

  public void setPriceId(String priceId) {
    this.priceId = priceId;
  }

  public String getPendingPlanCode() {
    return pendingPlanCode;
  }

  public void setPendingPlanCode(String pendingPlanCode) {
    this.pendingPlanCode = pendingPlanCode;
  }

  public int getFailedPaymentAttempts() {
    return failedPaymentAttempts;
  }

  public Instant getNextRetryAt() {
    return nextRetryAt;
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
