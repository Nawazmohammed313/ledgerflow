package com.ledgerflow.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Tenant isolation at the service layer: subscriptions are created, listed, changed and cancelled
 * only within the caller's tenant. A wrong-tenant id behaves exactly like a missing id — the error
 * never says "wrong tenant", so existence in another tenant is not leaked. (The HTTP layer is
 * covered by TenantFilterTest; the controller passes the resolved tenant through, never a
 * client-supplied one.)
 */
class SubscriptionTenantIsolationTest {

  private SubscriptionService service(
      SubscriptionRepository subs, PlanRepository plans, ProrationService proration) {
    return new SubscriptionService(subs, plans, mock(PriceRepository.class), proration);
  }

  private Plan starterPlan() {
    return new Plan("starter", "Starter", 2900, "USD", Plan.BillingPeriod.MONTHLY);
  }

  private Subscription activeSub(String tenantId) {
    Subscription sub =
        new Subscription(
            "cust-1", "starter", 1, LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 1));
    sub.setTenantId(tenantId);
    sub.transitionTo(SubscriptionStatus.ACTIVE);
    return sub;
  }

  @Test
  void createStampsTheCallerTenant() {
    SubscriptionRepository subs = mock(SubscriptionRepository.class);
    PlanRepository plans = mock(PlanRepository.class);
    when(plans.findById("starter")).thenReturn(Optional.of(starterPlan()));
    when(subs.save(any())).thenAnswer(inv -> inv.getArgument(0));

    Subscription created =
        service(subs, plans, mock(ProrationService.class))
            .create("cust-1", "starter", 1, "acme-corp");

    assertThat(created.getTenantId()).isEqualTo("acme-corp");
    verify(subs).save(any(Subscription.class));
  }

  @Test
  void listReturnsOnlyTheCallerTenant() {
    SubscriptionRepository subs = mock(SubscriptionRepository.class);
    Subscription acmeSub = activeSub("acme-corp");
    when(subs.findByTenantId("acme-corp")).thenReturn(List.of(acmeSub));

    List<Subscription> listed =
        service(subs, mock(PlanRepository.class), mock(ProrationService.class))
            .listForTenant("acme-corp");

    assertThat(listed).containsExactly(acmeSub);
    verify(subs).findByTenantId("acme-corp");
    verify(subs, never()).findAll();
  }

  @Test
  void cancelForAnotherTenantIsRejectedAndChangesNothing() {
    SubscriptionRepository subs = mock(SubscriptionRepository.class);
    Subscription acmeSub = activeSub("acme-corp");
    when(subs.findByIdAndTenantId(acmeSub.getId(), "other-tenant")).thenReturn(Optional.empty());

    assertThatThrownBy(
            () ->
                service(subs, mock(PlanRepository.class), mock(ProrationService.class))
                    .cancel("other-tenant", acmeSub.getId()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("unknown subscription");
    verify(subs, never()).save(any(Subscription.class));
  }

  @Test
  void cancelForOwnTenantWorks() {
    SubscriptionRepository subs = mock(SubscriptionRepository.class);
    Subscription acmeSub = activeSub("acme-corp");
    when(subs.findByIdAndTenantId(acmeSub.getId(), "acme-corp")).thenReturn(Optional.of(acmeSub));
    when(subs.save(any())).thenAnswer(inv -> inv.getArgument(0));

    Subscription cancelled =
        service(subs, mock(PlanRepository.class), mock(ProrationService.class))
            .cancel("acme-corp", acmeSub.getId());

    assertThat(cancelled.getStatus()).isEqualTo(SubscriptionStatus.CANCELLED);
  }

  @Test
  void changePlanForAnotherTenantIsRejectedBeforeAnyPricing() {
    SubscriptionRepository subs = mock(SubscriptionRepository.class);
    PlanRepository plans = mock(PlanRepository.class);
    ProrationService proration = mock(ProrationService.class);
    Subscription acmeSub = activeSub("acme-corp");
    when(subs.findByIdAndTenantId(acmeSub.getId(), "other-tenant")).thenReturn(Optional.empty());

    assertThatThrownBy(
            () ->
                service(subs, plans, proration)
                    .changePlan(
                        "other-tenant", acmeSub.getId(), "growth", LocalDate.of(2026, 12, 15)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("unknown subscription");
    verify(proration, never()).proratedNetCents(any(), any(), any(), any(), any());
    verify(subs, never()).save(any(Subscription.class));
  }
}
