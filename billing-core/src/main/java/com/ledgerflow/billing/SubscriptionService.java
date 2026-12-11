package com.ledgerflow.billing;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Subscription lifecycle: create, change plan (prorated), cancel, pause/resume, dunning. */
@Service
public class SubscriptionService {
  private final SubscriptionRepository subscriptions;
  private final PlanRepository plans;
  private final PriceRepository prices;
  private final ProrationService proration;

  public SubscriptionService(
      SubscriptionRepository subscriptions,
      PlanRepository plans,
      PriceRepository prices,
      ProrationService proration) {
    this.subscriptions = subscriptions;
    this.plans = plans;
    this.prices = prices;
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
    // Product → Price → Subscription (ADR 0016): the subscription is sold at the plan's default
    // price. A plan with no default price (pre-catalog rows) leaves priceId unset.
    if (plan.getDefaultPriceId() != null) {
      prices.findById(plan.getDefaultPriceId()).ifPresent(price -> sub.setPriceId(price.getId()));
    }
    sub.transitionTo(SubscriptionStatus.ACTIVE);
    return subscriptions.save(sub);
    // Note: the caller (ledgerflow-app) writes the outbox row in the same
    // transaction, so SUBSCRIPTION_CREATED is never published without the row.
  }

  /**
   * Tenant-scoped plan change with immediate proration (the previous behaviour). Delegates to
   * {@link #changePlan(String, String, String, LocalDate, ProrationBehavior)} with {@link
   * ProrationBehavior#IMMEDIATE}.
   */
  @Transactional
  public ChangePlanResult changePlan(
      String tenantId, String subscriptionId, String newPlanCode, LocalDate changeDate) {
    return changePlan(
        tenantId, subscriptionId, newPlanCode, changeDate, ProrationBehavior.IMMEDIATE);
  }

  /**
   * Tenant-scoped plan change. The subscription is looked up by (id, tenant): a caller from another
   * tenant gets the same "unknown subscription" error as for a missing id, so the lookup neither
   * mutates nor leaks another tenant's row.
   *
   * <p>{@link ProrationBehavior#IMMEDIATE} credits the unused remainder of the old plan and charges
   * the prorated remainder of the new plan now (see {@link ProrationService}). {@link
   * ProrationBehavior#NEXT_CYCLE} moves no money: the new plan is recorded as pending and takes
   * effect at renewal. Terminal subscriptions (CANCELLED, INCOMPLETE_EXPIRED) cannot change plan.
   */
  @Transactional
  public ChangePlanResult changePlan(
      String tenantId,
      String subscriptionId,
      String newPlanCode,
      LocalDate changeDate,
      ProrationBehavior behavior) {
    Subscription sub =
        subscriptions
            .findByIdAndTenantId(subscriptionId, tenantId)
            .orElseThrow(
                () -> new IllegalArgumentException("unknown subscription: " + subscriptionId));
    if (sub.getStatus().isTerminal()) {
      throw new IllegalStateTransitionException(
          "cannot change plan: subscription is " + sub.getStatus());
    }
    Plan newPlan =
        plans
            .findById(newPlanCode)
            .orElseThrow(() -> new IllegalArgumentException("unknown plan: " + newPlanCode));
    if (behavior == ProrationBehavior.NEXT_CYCLE) {
      sub.setPendingPlanCode(newPlanCode);
      subscriptions.save(sub);
      return new ChangePlanResult(sub, 0, behavior);
    }
    Plan oldPlan =
        plans
            .findById(sub.getPlanCode())
            .orElseThrow(() -> new IllegalArgumentException("unknown plan: " + sub.getPlanCode()));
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
    sub.setPendingPlanCode(null);
    if (newPlan.getDefaultPriceId() != null) {
      prices
          .findById(newPlan.getDefaultPriceId())
          .ifPresent(price -> sub.setPriceId(price.getId()));
    }
    subscriptions.save(sub);
    return new ChangePlanResult(sub, netCents, behavior);
  }

  /**
   * Tenant-scoped pause: ACTIVE or PAST_DUE → PAUSED. No charges are attempted while paused; a
   * paused subscription resumes with {@link #resume}. A terminal subscription cannot be paused.
   */
  @Transactional
  public Subscription pause(String tenantId, String subscriptionId) {
    Subscription sub = loadForTenant(tenantId, subscriptionId);
    sub.transitionTo(SubscriptionStatus.PAUSED);
    return subscriptions.save(sub);
  }

  /** Tenant-scoped resume: PAUSED → ACTIVE. Dunning state is untouched by a pause/resume. */
  @Transactional
  public Subscription resume(String tenantId, String subscriptionId) {
    Subscription sub = loadForTenant(tenantId, subscriptionId);
    sub.transitionTo(SubscriptionStatus.ACTIVE);
    return subscriptions.save(sub);
  }

  /**
   * Record a failed payment attempt (renewal or invoice charge) and apply the dunning decision for
   * the default settings (8 retries in 14 days; see {@link DunningSettings#defaults()}).
   *
   * @param paymentRetryable false for a hard decline (lost/stolen card, incorrect number, …):
   *     retries are exhausted immediately, never scheduled. True for a soft/transient failure.
   * @return the subscription after the decision was applied.
   */
  @Transactional
  public Subscription recordFailedPayment(
      String tenantId, String subscriptionId, boolean paymentRetryable) {
    return recordFailedPayment(
        tenantId, subscriptionId, paymentRetryable, DunningSettings.defaults());
  }

  /** Same as {@link #recordFailedPayment(String, String, boolean)} with explicit settings. */
  @Transactional
  public Subscription recordFailedPayment(
      String tenantId, String subscriptionId, boolean paymentRetryable, DunningSettings settings) {
    Subscription sub = loadForTenant(tenantId, subscriptionId);
    if (sub.getStatus() == SubscriptionStatus.PAUSED
        || sub.getStatus() == SubscriptionStatus.UNPAID
        || sub.getStatus().isTerminal()) {
      throw new IllegalStateTransitionException(
          "cannot record a failed payment: subscription is " + sub.getStatus());
    }
    DunningPolicy.DunningDecision decision =
        DunningPolicy.evaluate(
            sub.getFailedPaymentAttempts(), paymentRetryable, java.time.Instant.now(), settings);
    sub.applyDunningDecision(decision);
    return subscriptions.save(sub);
  }

  /**
   * A payment succeeded for this subscription: clear dunning state and restore entitlement
   * (PAST_DUE / UNPAID / INCOMPLETE → ACTIVE). Looked up by id alone — invoices are not
   * tenant-partitioned yet (ADR 0006), so the charge path that calls this does not have a tenant;
   * see ADR 0016. A no-op for subscriptions that are already ACTIVE, TRIALING or PAUSED.
   */
  @Transactional
  public Subscription recordSuccessfulPayment(String subscriptionId) {
    Subscription sub =
        subscriptions
            .findById(subscriptionId)
            .orElseThrow(
                () -> new IllegalArgumentException("unknown subscription: " + subscriptionId));
    sub.recordSuccessfulPayment();
    return subscriptions.save(sub);
  }

  /**
   * Record a failed payment attempt for a subscription, looked up by id alone — same tenant gap as
   * {@link #recordSuccessfulPayment(String)}: the charge path has no tenant. Guards are the same as
   * the tenant-scoped overload (PAUSED / UNPAID / terminal reject).
   */
  @Transactional
  public Subscription recordFailedPayment(String subscriptionId, boolean paymentRetryable) {
    Subscription sub =
        subscriptions
            .findById(subscriptionId)
            .orElseThrow(
                () -> new IllegalArgumentException("unknown subscription: " + subscriptionId));
    if (sub.getStatus() == SubscriptionStatus.PAUSED
        || sub.getStatus() == SubscriptionStatus.UNPAID
        || sub.getStatus().isTerminal()) {
      throw new IllegalStateTransitionException(
          "cannot record a failed payment: subscription is " + sub.getStatus());
    }
    DunningPolicy.DunningDecision decision =
        DunningPolicy.evaluate(
            sub.getFailedPaymentAttempts(),
            paymentRetryable,
            java.time.Instant.now(),
            DunningSettings.defaults());
    sub.applyDunningDecision(decision);
    return subscriptions.save(sub);
  }

  private Subscription loadForTenant(String tenantId, String subscriptionId) {
    return subscriptions
        .findByIdAndTenantId(subscriptionId, tenantId)
        .orElseThrow(() -> new IllegalArgumentException("unknown subscription: " + subscriptionId));
  }

  /**
   * Tenant-scoped cancel — see {@link #changePlan} for why the lookup is by (id, tenant) and why
   * the error message never says "wrong tenant".
   */
  @Transactional
  public Subscription cancel(String tenantId, String subscriptionId) {
    Subscription sub = loadForTenant(tenantId, subscriptionId);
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

  public record ChangePlanResult(
      Subscription subscription, long netCents, ProrationBehavior behavior) {
    /** Compatibility constructor: the old two-argument result was always IMMEDIATE. */
    public ChangePlanResult(Subscription subscription, long netCents) {
      this(subscription, netCents, ProrationBehavior.IMMEDIATE);
    }
  }
}
