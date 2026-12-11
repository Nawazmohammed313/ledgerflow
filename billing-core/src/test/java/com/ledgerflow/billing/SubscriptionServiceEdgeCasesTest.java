package com.ledgerflow.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Subscription-service edges: cancelled subscriptions, quantity-aware proration,
 * cancel-at-period-end, tenant with nothing. Lookups are by (id, tenant): a wrong-tenant id is
 * indistinguishable from a missing one.
 */
@ExtendWith(MockitoExtension.class)
class SubscriptionServiceEdgeCasesTest {
  @Mock SubscriptionRepository subscriptions;
  @Mock PlanRepository plans;
  @Mock PriceRepository prices;

  private static final String TENANT = "tenant-1";

  private SubscriptionService service() {
    return new SubscriptionService(subscriptions, plans, prices, new ProrationService());
  }

  private Subscription activeSub(int quantity) {
    Subscription sub =
        new Subscription(
            "cust_demo_001",
            "PRO_MONTHLY",
            quantity,
            LocalDate.of(2026, 1, 1),
            LocalDate.of(2026, 2, 1));
    sub.transitionTo(SubscriptionStatus.ACTIVE);
    return sub;
  }

  private Plan plan(String code, long cents) {
    return new Plan(code, code, cents, "USD", Plan.BillingPeriod.MONTHLY);
  }

  private void stubSub(Subscription sub) {
    when(subscriptions.findByIdAndTenantId("sub_1", TENANT)).thenReturn(Optional.of(sub));
  }

  @Test
  void changePlanOnCancelledSubscriptionIsRejected() {
    Subscription sub = activeSub(1);
    sub.transitionTo(SubscriptionStatus.CANCELLED);
    stubSub(sub);
    assertThatThrownBy(
            () -> service().changePlan(TENANT, "sub_1", "PRO2", LocalDate.of(2026, 1, 16)))
        .isInstanceOf(IllegalStateTransitionException.class);
  }

  @Test
  void changePlanIsQuantityAware() {
    // Quantity 2, Jan 16 leaves 16 of 31 days: net is 2x the per-seat net (1600 -> 3200).
    Subscription sub = activeSub(2);
    stubSub(sub);
    when(plans.findById("PRO_MONTHLY")).thenReturn(Optional.of(plan("PRO_MONTHLY", 3100)));
    when(plans.findById("PRO2")).thenReturn(Optional.of(plan("PRO2", 6200)));
    when(subscriptions.save(any())).thenAnswer(inv -> inv.getArgument(0));
    SubscriptionService.ChangePlanResult result =
        service().changePlan(TENANT, "sub_1", "PRO2", LocalDate.of(2026, 1, 16));
    assertThat(result.netCents()).isEqualTo(3200);
  }

  @Test
  void cancelAtPeriodEndKeepsSubscriptionActive() {
    Subscription sub = activeSub(1);
    stubSub(sub);
    when(subscriptions.save(any())).thenAnswer(inv -> inv.getArgument(0));
    Subscription cancelled = service().cancelAtPeriodEnd(TENANT, "sub_1");
    assertThat(cancelled.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    assertThat(cancelled.isCancelAtPeriodEnd()).isTrue();
  }

  @Test
  void cancelAtPeriodEndOnCancelledSubscriptionIsRejected() {
    Subscription sub = activeSub(1);
    sub.transitionTo(SubscriptionStatus.CANCELLED);
    stubSub(sub);
    assertThatThrownBy(() -> service().cancelAtPeriodEnd(TENANT, "sub_1"))
        .isInstanceOf(IllegalStateTransitionException.class);
  }

  @Test
  void tenantWithNoSubscriptionsGetsEmptyListNotNullOrError() {
    when(subscriptions.findByTenantId("tenant-empty")).thenReturn(List.of());
    assertThat(service().listForTenant("tenant-empty")).isEmpty();
  }

  @Test
  void createRejectsZeroQuantity() {
    // Quantity is validated before any repository lookup, so no
    // plan stubbing is needed (or allowed, under strict Mockito).
    assertThatThrownBy(() -> service().create("cust_1", "PRO_MONTHLY", 0, "tenant-1"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void scheduledCancellationCanBeRevoked() {
    Subscription sub = activeSub(1);
    sub.scheduleCancellationAtPeriodEnd();
    assertThat(sub.isCancelAtPeriodEnd()).isTrue();
    sub.revokeScheduledCancellation();
    assertThat(sub.isCancelAtPeriodEnd()).isFalse();
    assertThat(sub.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
  }
}
