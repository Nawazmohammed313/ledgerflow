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

/** Dunning through the service: failed payments move the state machine, successes reset it. */
@ExtendWith(MockitoExtension.class)
class SubscriptionDunningTest {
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
            "cust_demo_001", "PRO_MONTHLY", 1, LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 1));
    sub.transitionTo(SubscriptionStatus.ACTIVE);
    return sub;
  }

  private void stubSub(Subscription sub) {
    when(subscriptions.findByIdAndTenantId("sub_1", TENANT)).thenReturn(Optional.of(sub));
    when(subscriptions.save(any())).thenAnswer(inv -> inv.getArgument(0));
  }

  @Test
  void softFailureMovesActiveToPastDueWithRetryScheduled() {
    Subscription sub = activeSub();
    stubSub(sub);
    Subscription after = service().recordFailedPayment(TENANT, "sub_1", true);
    assertThat(after.getStatus()).isEqualTo(SubscriptionStatus.PAST_DUE);
    assertThat(after.getFailedPaymentAttempts()).isEqualTo(1);
    assertThat(after.getNextRetryAt()).isNotNull();
  }

  @Test
  void hardDeclineExhaustsImmediatelyToUnpaid() {
    Subscription sub = activeSub();
    stubSub(sub);
    Subscription after = service().recordFailedPayment(TENANT, "sub_1", false);
    assertThat(after.getStatus()).isEqualTo(SubscriptionStatus.UNPAID);
    assertThat(after.getFailedPaymentAttempts()).isEqualTo(1);
    assertThat(after.getNextRetryAt()).isNull();
  }

  @Test
  void ninthSoftFailureExhaustsToUnpaidAfterEightRetries() {
    // 8 retries are scheduled (after failures 1-8); the 9th failure exhausts.
    Subscription sub = activeSub();
    stubSub(sub);
    Subscription after = sub;
    for (int i = 0; i < 8; i++) {
      after = service().recordFailedPayment(TENANT, "sub_1", true);
    }
    assertThat(after.getStatus()).isEqualTo(SubscriptionStatus.PAST_DUE);
    assertThat(after.getFailedPaymentAttempts()).isEqualTo(8);
    assertThat(after.getNextRetryAt()).isNotNull();
    after = service().recordFailedPayment(TENANT, "sub_1", true);
    assertThat(after.getStatus()).isEqualTo(SubscriptionStatus.UNPAID);
    assertThat(after.getFailedPaymentAttempts()).isEqualTo(9);
    assertThat(after.getNextRetryAt()).isNull();
  }

  @Test
  void successfulPaymentRestoresActiveAndResetsAttempts() {
    Subscription sub = activeSub();
    stubSub(sub);
    service().recordFailedPayment(TENANT, "sub_1", true);
    assertThat(sub.getStatus()).isEqualTo(SubscriptionStatus.PAST_DUE);
    when(subscriptions.findById("sub_1")).thenReturn(Optional.of(sub));
    Subscription after = service().recordSuccessfulPayment("sub_1");
    assertThat(after.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
    assertThat(after.getFailedPaymentAttempts()).isZero();
    assertThat(after.getNextRetryAt()).isNull();
  }

  @Test
  void failedPaymentOnPausedSubscriptionIsRejected() {
    Subscription sub = activeSub();
    sub.transitionTo(SubscriptionStatus.PAUSED);
    // Only the lookup is stubbed: recordFailedPayment rejects a PAUSED
    // subscription before any save, so a save stubbing would be unused.
    when(subscriptions.findByIdAndTenantId("sub_1", TENANT)).thenReturn(Optional.of(sub));
    assertThatThrownBy(() -> service().recordFailedPayment(TENANT, "sub_1", true))
        .isInstanceOf(IllegalStateTransitionException.class);
  }

  @Test
  void pauseAndResumeRoundTrip() {
    Subscription sub = activeSub();
    stubSub(sub);
    assertThat(service().pause(TENANT, "sub_1").getStatus()).isEqualTo(SubscriptionStatus.PAUSED);
    assertThat(service().resume(TENANT, "sub_1").getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
  }

  @Test
  void firstPaymentFailureOnTrialingGoesIncomplete() {
    Subscription sub =
        new Subscription(
            "cust_demo_001", "PRO_MONTHLY", 1, LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 1));
    stubSub(sub);
    Subscription after = service().recordFailedPayment(TENANT, "sub_1", true);
    assertThat(after.getStatus()).isEqualTo(SubscriptionStatus.INCOMPLETE);
  }
}
