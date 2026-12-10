package com.ledgerflow.meteringservice.kafka;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.ledgerflow.metering.MeteringService;
import com.ledgerflow.metering.UsageEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * The metering service's Kafka consumer adapter: payload parsing and the malformed-payload policy
 * (log + skip, never throw, never stall the partition). Written in a VM without Java/Maven — run
 * {@code mvn test} before claiming a green build.
 */
class MeteringUsageConsumerTest {

  @Test
  void extractReadsStringAndNumberFields() {
    String json =
        "{\"eventId\": \"evt_1\", \"subscriptionId\": \"sub_1\", "
            + "\"metric\": \"api_calls\", \"quantity\": 1500}";
    assertEquals("evt_1", MeteringUsageConsumer.extract(json, "eventId").orElse(null));
    assertEquals("sub_1", MeteringUsageConsumer.extract(json, "subscriptionId").orElse(null));
    assertEquals("api_calls", MeteringUsageConsumer.extract(json, "metric").orElse(null));
    assertEquals("1500", MeteringUsageConsumer.extract(json, "quantity").orElse(null));
    assertTrue(MeteringUsageConsumer.extract(json, "missing").isEmpty());
    assertTrue(MeteringUsageConsumer.extract(null, "eventId").isEmpty());
    assertTrue(MeteringUsageConsumer.extract("not json at all", "eventId").isEmpty());
  }

  @Test
  void validEventIsIngested() {
    MeteringService metering = mock(MeteringService.class);
    MeteringUsageConsumer consumer = new MeteringUsageConsumer(metering);
    consumer.onUsageEvent(
        "{\"eventId\": \"evt_1\", \"subscriptionId\": \"sub_1\", "
            + "\"metric\": \"api_calls\", \"quantity\": 1500}");
    ArgumentCaptor<UsageEvent> captor = ArgumentCaptor.forClass(UsageEvent.class);
    verify(metering).ingest(captor.capture());
    assertEquals("evt_1", captor.getValue().getEventId());
    assertEquals("sub_1", captor.getValue().getSubscriptionId());
    assertEquals(1500L, captor.getValue().getQuantity());
  }

  @Test
  void malformedEventsAreSkippedWithoutThrowing() {
    MeteringService metering = mock(MeteringService.class);
    MeteringUsageConsumer consumer = new MeteringUsageConsumer(metering);
    // Missing quantity.
    consumer.onUsageEvent(
        "{\"eventId\": \"evt_1\", \"subscriptionId\": \"sub_1\", " + "\"metric\": \"api_calls\"}");
    // Non-numeric quantity.
    consumer.onUsageEvent(
        "{\"eventId\": \"evt_2\", \"subscriptionId\": \"sub_1\", "
            + "\"metric\": \"api_calls\", \"quantity\": \"lots\"}");
    // Null / blank payload.
    consumer.onUsageEvent(null);
    consumer.onUsageEvent("  ");
    verify(metering, never()).ingest(org.mockito.ArgumentMatchers.any());
  }
}
