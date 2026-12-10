package com.ledgerflow.metering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Metering edges: negative / blank usage events, zero-quantity heartbeat, overflow. */
@ExtendWith(MockitoExtension.class)
class MeteringEdgeCasesTest {
  @Mock UsageEventRepository repository;

  @Test
  void negativeQuantityIsRejectedAtConstruction() {
    assertThatThrownBy(() -> new UsageEvent("evt_neg", "sub_1", "api_calls", -5))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("quantity must be >= 0");
  }

  @Test
  void blankIdentifiersAreRejected() {
    assertThatThrownBy(() -> new UsageEvent(" ", "sub_1", "api_calls", 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new UsageEvent("evt_1", null, "api_calls", 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new UsageEvent("evt_1", "sub_1", "", 1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void zeroQuantityHeartbeatIsAcceptedButBillsNothing() {
    MeteringService service = new MeteringService(repository);
    UsageEvent heartbeat = new UsageEvent("evt_hb", "sub_demo_001", "api_calls", 0);
    when(repository.existsById("evt_hb")).thenReturn(false);
    assertThat(service.ingest(heartbeat)).isTrue();
    when(repository.totalQuantity("sub_demo_001", "api_calls")).thenReturn(0L);
    assertThat(service.priceCents("sub_demo_001", "api_calls", 2)).isZero();
  }

  @Test
  void newEventIsAccepted() {
    MeteringService service = new MeteringService(repository);
    when(repository.existsById("evt_new")).thenReturn(false);
    assertThat(service.ingest(new UsageEvent("evt_new", "sub_1", "api_calls", 10))).isTrue();
  }

  @Test
  void pricingOverflowThrowsInsteadOfWrapping() {
    MeteringService service = new MeteringService(repository);
    when(repository.totalQuantity("sub_demo_001", "api_calls")).thenReturn(Long.MAX_VALUE);
    assertThatThrownBy(() -> service.priceCents("sub_demo_001", "api_calls", 2))
        .isInstanceOf(ArithmeticException.class);
  }

  @Test
  void unknownSubscriptionTotalsZero() {
    MeteringService service = new MeteringService(repository);
    when(repository.totalQuantity("sub_nobody", "api_calls")).thenReturn(0L);
    assertThat(service.totalQuantity("sub_nobody", "api_calls")).isZero();
    assertThat(service.priceCents("sub_nobody", "api_calls", 2)).isZero();
  }
}
