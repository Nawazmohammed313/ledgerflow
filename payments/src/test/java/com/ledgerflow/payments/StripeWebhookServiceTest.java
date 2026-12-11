package com.ledgerflow.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerflow.payments.StripeWebhookService.StripeWebhookEvent;
import org.junit.jupiter.api.Test;

/** Webhook fulfilment routing: known types fulfil, unknown types are acknowledged, not failed. */
class StripeWebhookServiceTest {
  private StripeWebhookService service(PaymentService payments) {
    return new StripeWebhookService(payments);
  }

  private StripeWebhookEvent event(String json) throws Exception {
    return new ObjectMapper().readValue(json, StripeWebhookEvent.class);
  }

  @Test
  void succeededEventFulfilsWithThePayloadAmount() throws Exception {
    PaymentService payments = mock(PaymentService.class);
    when(payments.fulfilFromWebhook(anyString(), anyLong(), anyString())).thenReturn(true);
    StripeWebhookEvent evt =
        event(
            """
            {"id":"evt_1","type":"payment_intent.succeeded",
             "data":{"object":{"id":"pi_123","amount":4999,"currency":"usd"}}}""");
    assertThat(service(payments).handle(evt)).isTrue();
    verify(payments).fulfilFromWebhook("pi_123", 4999L, "USD");
  }

  @Test
  void failedEventMapsTheDeclineCode() throws Exception {
    PaymentService payments = mock(PaymentService.class);
    when(payments.recordFailureFromWebhook(anyString(), eq(PaymentDeclineCode.LOST_CARD)))
        .thenReturn(true);
    StripeWebhookEvent evt =
        event(
            """
            {"id":"evt_2","type":"payment_intent.payment_failed",
             "data":{"object":{"id":"pi_456",
              "last_payment_error":{"decline_code":"lost_card"}}}}""");
    assertThat(service(payments).handle(evt)).isTrue();
    verify(payments).recordFailureFromWebhook("pi_456", PaymentDeclineCode.LOST_CARD);
  }

  @Test
  void unknownEventTypeIsIgnoredNotFailed() throws Exception {
    PaymentService payments = mock(PaymentService.class);
    StripeWebhookEvent evt =
        event("{\"id\":\"evt_3\",\"type\":\"customer.created\",\"data\":{\"object\":{}}}");
    assertThat(service(payments).handle(evt)).isFalse();
  }

  @Test
  void unknownFieldsDoNotBreakParsing() throws Exception {
    StripeWebhookEvent evt =
        event(
            """
            {"id":"evt_4","type":"payment_intent.succeeded","livemode":false,
             "created":1766000000,"api_version":"2024-06-20",
             "data":{"object":{"id":"pi_789","amount":100,"currency":"eur",
              "charges":{"data":[{"id":"ch_1"}]}}}}""");
    assertThat(evt.id()).isEqualTo("evt_4");
    assertThat(evt.data().object().amount()).isEqualTo(100L);
  }
}
