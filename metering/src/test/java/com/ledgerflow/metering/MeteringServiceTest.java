package com.ledgerflow.metering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class MeteringServiceTest {
  @Mock UsageEventRepository repository;

  @Test
  void duplicateEventIsIgnored() {
    UsageEvent event = new UsageEvent("evt_1", "sub_demo_001", "api_calls", 100);
    when(repository.existsById("evt_1")).thenReturn(true);
    MeteringService service = new MeteringService(repository);
    assertThat(service.ingest(event)).isFalse();
  }

  @Test
  void pricingMultipliesQuantityByUnitPrice() {
    when(repository.totalQuantity("sub_demo_001", "api_calls")).thenReturn(1500L);
    MeteringService service = new MeteringService(repository);
    assertThat(service.priceCents("sub_demo_001", "api_calls", 2)).isEqualTo(3000);
  }
}
