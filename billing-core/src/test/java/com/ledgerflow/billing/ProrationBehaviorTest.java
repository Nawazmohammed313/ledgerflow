package com.ledgerflow.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Proration behaviour (ADR 0016): immediate moves money now, next-cycle defers it. */
@ExtendWith(MockitoExtension.class)
class ProrationBehaviorTest {
  @Mock SubscriptionRepository subscriptions;
  @Mock PlanRepository plans;
  @Mock PriceRepository prices;

  private static final String TENANT = "tenant-1";

  private SubscriptionService service() {
    return new SubscriptionService(subscriptions, plans, prices, new ProrationService());
  }

  private Subscription activeSub() {
    Subscription sub =
        new Subscription(
            "cust_demo_001", "PRO_MONTHLY", 1, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1));
    sub.transitionTo(SubscriptionStatus.ACTIVE);
    return sub;
  }

  private void stubNewPlan() {
    when(plans.findById("SCALE_ANNUAL"))
        .thenReturn(
            Optional.of(
                new Plan("SCALE_ANNUAL", "Scale", 49900, "USD", Plan.BillingPeriod.ANNUAL)));
  }

  private void stubPlans() {
    when(plans.findById("PRO_MONTHLY"))
        .thenReturn(
            Optional.of(new Plan("PRO_MONTHLY", "Pro", 4999, "USD", Plan.BillingPeriod.MONTHLY)));
    stubNewPlan();
  }

  @Test
  void nextCycleDefersTheChangeAndMovesNoMoney() {
    Subscription sub = activeSub();
    when(subscriptions.findByIdAndTenantId("sub_1", TENANT)).thenReturn(Optional.of(sub));
    when(subscriptions.save(any())).thenAnswer(inv -> inv.getArgument(0));
    // NEXT_CYCLE only looks up the new plan; the current plan is never read.
    stubNewPlan();
    SubscriptionService.ChangePlanResult result =
        service()
            .changePlan(
                TENANT,
                "sub_1",
                "SCALE_ANNUAL",
                LocalDate.of(2026, 1, 16),
                ProrationBehavior.NEXT_CYCLE);
    assertThat(result.netCents()).isZero();
    assertThat(result.behavior()).isEqualTo(ProrationBehavior.NEXT_CYCLE);
    assertThat(result.subscription().getPlanCode()).isEqualTo("PRO_MONTHLY");
    assertThat(result.subscription().getPendingPlanCode()).isEqualTo("SCALE_ANNUAL");
  }

  @Test
  void immediateStillProratesAndClearsPending() {
    Subscription sub = activeSub();
    sub.setPendingPlanCode("SCALE_ANNUAL");
    when(subscriptions.findByIdAndTenantId("sub_1", TENANT)).thenReturn(Optional.of(sub));
    when(subscriptions.save(any())).thenAnswer(inv -> inv.getArgument(0));
    stubPlans();
    SubscriptionService.ChangePlanResult result =
        service()
            .changePlan(
                TENANT,
                "sub_1",
                "SCALE_ANNUAL",
                LocalDate.of(2026, 1, 16),
                ProrationBehavior.IMMEDIATE);
    assertThat(result.netCents()).isNotZero();
    assertThat(result.subscription().getPlanCode()).isEqualTo("SCALE_ANNUAL");
    assertThat(result.subscription().getPendingPlanCode()).isNull();
  }

  @Test
  void changePlanOnIncompleteExpiredIsRejected() {
    Subscription sub =
        new Subscription(
            "cust_demo_001", "PRO_MONTHLY", 1, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1));
    sub.transitionTo(SubscriptionStatus.INCOMPLETE);
    sub.transitionTo(SubscriptionStatus.INCOMPLETE_EXPIRED);
    when(subscriptions.findByIdAndTenantId("sub_1", TENANT)).thenReturn(Optional.of(sub));
    assertThatThrownBy(
            () ->
                service()
                    .changePlan(
                        TENANT,
                        "sub_1",
                        "SCALE_ANNUAL",
                        LocalDate.of(2026, 1, 16),
                        ProrationBehavior.NEXT_CYCLE))
        .isInstanceOf(IllegalStateTransitionException.class);
  }
}
