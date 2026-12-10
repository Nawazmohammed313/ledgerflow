package com.ledgerflow.billing;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Subscription lifecycle: create, change plan (prorated), cancel. */
@Service
public class SubscriptionService {
  private final SubscriptionRepository subscriptions;
  private final PlanRepository plans;
  private final ProrationService proration;

  public SubscriptionService(
      SubscriptionRepository subscriptions, PlanRepository plans, ProrationService proration) {
    this.subscriptions = subscriptions;
    this.plans = plans;
    this.proration = proration;
  }

  @Transactional
  public Subscription create(String customerId, String planCode, int quantity, String tenantId) {
    if (quantity < 1) throw new IllegalArgumentException("quantity must be >= 1");
    Plan plan =
        plans
            .findById(planCode)
            .orElseThrow(() -> new IllegalArgumentException("unknown plan: " + planCode));
    LocalDate start = LocalDate.now();
    // Month-end clamping lives in BillingDates: a 31 Jan start renews
    // 28 Feb, never 2/3 Mar (see BillingDatesTest).
    LocalDate end = BillingDates.nextBillingDate(start, plan.getBillingPeriod());
    Subscription sub = new Subscription(customerId, planCode, quantity, start, end);
    sub.setTenantId(tenantId);
    sub.transitionTo(SubscriptionStatus.ACTIVE);
    return subscriptions.save(sub);
    // Note: the caller (ledgerflow-app) writes the outbox row in the same
    // transaction, so SUBSCRIPTION_CREATED is never published without the row.
  }

  /**
   * Tenant-scoped plan change. The subscription is looked up by (id, tenant): a caller from another
   * tenant gets the same "unknown subscription" error as for a missing id, so the lookup neither
   * mutates nor leaks another tenant's row.
   */
  @Transactional
  public ChangePlanResult changePlan(
      String tenantId, String subscriptionId, String newPlanCode, LocalDate changeDate) {
    Subscription sub =
        subscriptions
            .findByIdAndTenantId(subscriptionId, tenantId)
            .orElseThrow(
                () -> new IllegalArgumentException("unknown subscription: " + subscriptionId));
    if (sub.getStatus() == SubscriptionStatus.CANCELLED) {
      throw new IllegalStateTransitionException("cannot change plan: subscription is CANCELLED");
    }
    Plan oldPlan =
        plans
            .findById(sub.getPlanCode())
            .orElseThrow(() -> new IllegalArgumentException("unknown plan: " + sub.getPlanCode()));
    Plan newPlan =
        plans
            .findById(newPlanCode)
            .orElseThrow(() -> new IllegalArgumentException("unknown plan: " + newPlanCode));
    // Prices are per seat: a quantity-2 subscription prorates on 2x
    // the plan price. (Previously the quantity was silently ignored.)
    long netCents =
        proration.proratedNetCents(
            sub.getCurrentPeriodStart(),
            sub.getCurrentPeriodEnd(),
            changeDate,
            oldPlan.price().multiply(sub.getQuantity()),
            newPlan.price().multiply(sub.getQuantity()));
    sub.setPlanCode(newPlanCode);
    subscriptions.save(sub);
    return new ChangePlanResult(sub, netCents);
  }

  /**
   * Tenant-scoped cancel — see {@link #changePlan} for why the lookup is by (id, tenant) and why
   * the error message never says "wrong tenant".
   */
  @Transactional
  public Subscription cancel(String tenantId, String subscriptionId) {
    Subscription sub =
        subscriptions
            .findByIdAndTenantId(subscriptionId, tenantId)
            .orElseThrow(
                () -> new IllegalArgumentException("unknown subscription: " + subscriptionId));
    sub.transitionTo(SubscriptionStatus.CANCELLED);
    return subscriptions.save(sub);
  }

  /**
   * Tenant-scoped end-of-period cancel — same (id, tenant) rule as {@link #cancel}: a caller from
   * another tenant must not be able to schedule a cancellation on a subscription that is not
   * theirs.
   */
  @Transactional
  public Subscription cancelAtPeriodEnd(String tenantId, String subscriptionId) {
    Subscription sub =
        subscriptions
            .findByIdAndTenantId(subscriptionId, tenantId)
            .orElseThrow(
                () -> new IllegalArgumentException("unknown subscription: " + subscriptionId));
    sub.scheduleCancellationAtPeriodEnd();
    return subscriptions.save(sub);
  }

  /** Tenant-scoped list — the only list the API exposes (see TenantFilter). */
  public List<Subscription> listForTenant(String tenantId) {
    return subscriptions.findByTenantId(tenantId);
  }

  /**
   * Cursor-paginated tenant list (ADR-0014). A missing cursor starts at the beginning; a malformed
   * cursor is a 400. Fetches limit+1 rows to decide whether a next page exists.
   */
  public CursorPage.Page<Subscription> listForTenant(String tenantId, int limit, String cursor) {
    int pageSize = CursorPage.limit(limit, 50, 100);
    CursorPage.Cursor position =
        cursor == null || cursor.isBlank()
            ? new CursorPage.Cursor(Instant.EPOCH, "")
            : CursorPage.decode(cursor)
                .orElseThrow(() -> new IllegalArgumentException("invalid cursor"));
    List<Subscription> fetched =
        subscriptions.findPageAfter(
            tenantId, position.timestamp(), position.id(), PageRequest.of(0, pageSize + 1));
    return CursorPage.of(
        fetched, pageSize, s -> new CursorPage.Cursor(s.getCreatedAt(), s.getId()));
  }

  public record ChangePlanResult(Subscription subscription, long netCents) {}
}
