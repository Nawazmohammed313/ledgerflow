package com.ledgerflow.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The simulated provider: deterministic outcomes, provider-side idempotency, no real money. */
class SimulatedPaymentProviderTest {
  private final SimulatedPaymentProvider provider = new SimulatedPaymentProvider();

  private PaymentChargeRequest request(String key, String scenario) {
    return new PaymentChargeRequest(key, 4999, "USD", "inv_1", "Invoice inv_1", scenario);
  }

  @Test
  void successReturnsAReference() {
    PaymentProviderResult result = provider.charge(request("key-1", null));
    assertThat(result.outcome()).isEqualTo(PaymentProviderResult.Outcome.SUCCEEDED);
    assertThat(result.providerReference()).startsWith("ch_sim_");
  }

  @Test
  void sameKeyReturnsTheFirstResultWithoutChargingTwice() {
    PaymentProviderResult first = provider.charge(request("key-2", null));
    PaymentProviderResult second = provider.charge(request("key-2", "lost_card"));
    assertThat(second).isEqualTo(first);
    assertThat(second.outcome()).isEqualTo(PaymentProviderResult.Outcome.SUCCEEDED);
  }

  @Test
  void scenariosProduceTheRightOutcomes() {
    assertThat(provider.charge(request("key-3", "insufficient_funds")).declineCode())
        .isEqualTo(PaymentDeclineCode.INSUFFICIENT_FUNDS);
    assertThat(provider.charge(request("key-4", "lost_card")).declineCode())
        .isEqualTo(PaymentDeclineCode.LOST_CARD);
    assertThat(provider.charge(request("key-5", "requires_action")).outcome())
        .isEqualTo(PaymentProviderResult.Outcome.REQUIRES_ACTION);
  }

  @Test
  void timeoutThrowsTransientlyAndLeavesNoRecord() {
    assertThatThrownBy(() -> provider.charge(request("key-6", "timeout")))
        .isInstanceOf(ProviderUnavailableException.class);
    assertThat(provider.statusQuery("key-6")).isEmpty();
  }

  @Test
  void statusQueryFindsACompletedCharge() {
    provider.charge(request("key-7", null));
    Optional<PaymentProviderResult> found = provider.statusQuery("key-7");
    assertThat(found).isPresent();
    assertThat(found.get().outcome()).isEqualTo(PaymentProviderResult.Outcome.SUCCEEDED);
  }
}
