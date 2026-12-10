package com.ledgerflow.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ledgerflow.app.kafka.BillingEventConsumer;
import com.ledgerflow.app.kafka.ProcessedEventRepository;
import com.ledgerflow.invoicing.InvoiceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Billing-consumer edges: malformed payloads never throw, never invoice, never stall. */
@ExtendWith(MockitoExtension.class)
class BillingEventConsumerEdgeCasesTest {
  @Mock InvoiceService invoices;
  @Mock ProcessedEventRepository processed;

  private BillingEventConsumer consumer() {
    return new BillingEventConsumer(invoices, processed);
  }

  private static final String VALID =
      "{\"eventId\":\"evt_1\",\"type\":\"SUBSCRIPTION_CREATED\","
          + "\"subscriptionId\":\"sub_1\",\"amountCents\":4999,\"currency\":\"USD\"}";

  @Test
  void validEventGeneratesInvoiceOnce() {
    consumer().onBillingEvent(VALID);
    verify(invoices).generate("sub_1", 4999, "USD");
    verify(processed).save(any());
  }

  @Test
  void nullPayloadIsSkippedWithoutInvoice() {
    consumer().onBillingEvent(null);
    verifyNoInteractions(invoices, processed);
  }

  @Test
  void blankPayloadIsSkippedWithoutInvoice() {
    consumer().onBillingEvent("   ");
    verifyNoInteractions(invoices, processed);
  }

  @Test
  void malformedAmountIsSkippedNotRetried() {
    consumer()
        .onBillingEvent(
            "{\"eventId\":\"evt_bad\",\"type\":\"SUBSCRIPTION_CREATED\","
                + "\"subscriptionId\":\"sub_1\",\"amountCents\":\"abc\",\"currency\":\"USD\"}");
    verifyNoInteractions(invoices);
    verify(processed, never()).save(any());
  }

  @Test
  void missingSubscriptionIdIsSkipped() {
    consumer()
        .onBillingEvent(
            "{\"eventId\":\"evt_bad2\",\"type\":\"SUBSCRIPTION_CREATED\","
                + "\"amountCents\":4999,\"currency\":\"USD\"}");
    verifyNoInteractions(invoices);
  }

  @Test
  void missingAmountIsSkipped() {
    consumer()
        .onBillingEvent(
            "{\"eventId\":\"evt_bad3\",\"type\":\"SUBSCRIPTION_CREATED\","
                + "\"subscriptionId\":\"sub_1\",\"currency\":\"USD\"}");
    verifyNoInteractions(invoices);
  }

  @Test
  void unknownEventTypeIsRecordedAsProcessedButGeneratesNothing() {
    consumer()
        .onBillingEvent(
            "{\"eventId\":\"evt_unknown\",\"type\":\"PLAN_UPDATED\",\"subscriptionId\":\"sub_1\"}");
    verifyNoInteractions(invoices);
    verify(processed).save(any());
  }

  @Test
  void duplicateEventIsSkipped() {
    when(processed.existsById("evt_1")).thenReturn(true);
    consumer().onBillingEvent(VALID);
    verifyNoInteractions(invoices);
    verify(processed, never()).save(any());
  }

  @Test
  void extractHandlesNullTruncatedAndMissingFields() {
    assertThat(BillingEventConsumer.extract(null, "eventId")).isEmpty();
    assertThat(BillingEventConsumer.extract("{\"eventId\":", "eventId")).isEmpty();
    assertThat(BillingEventConsumer.extract("{\"eventId\":\"evt_9\"}", "type")).isEmpty();
    assertThat(BillingEventConsumer.extract("{\"amountCents\": 4999}", "amountCents"))
        .contains("4999");
    assertThat(BillingEventConsumer.extract("{\"amountCents\": -5}", "amountCents")).contains("-5");
  }
}
