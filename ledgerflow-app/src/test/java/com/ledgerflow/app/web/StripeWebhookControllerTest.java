package com.ledgerflow.app.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerflow.app.kafka.ProcessedEventRepository;
import com.ledgerflow.payments.StripeWebhookService;
import com.ledgerflow.payments.StripeWebhookVerifier;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** Webhook endpoint (ADR 0018): verify → dedupe → fulfil, in that order. Plain unit test. */
class StripeWebhookControllerTest {
  private static final String SECRET = "whsec_test_secret";
  private static final long NOW = Instant.now().getEpochSecond();

  private StripeWebhookController controller(
      StripeWebhookService webhooks, ProcessedEventRepository processed, String secret) {
    return new StripeWebhookController(webhooks, processed, new ObjectMapper(), secret);
  }

  private String signatureFor(byte[] body) {
    String payload = NOW + "." + new String(body, StandardCharsets.UTF_8);
    return "t=" + NOW + ",v1=" + StripeWebhookVerifier.hmacSha256Hex(payload, SECRET);
  }

  @Test
  void noSecretConfiguredAnswers503() {
    StripeWebhookController c =
        controller(mock(StripeWebhookService.class), mock(ProcessedEventRepository.class), "");
    assertThat(c.stripe("{}".getBytes(StandardCharsets.UTF_8), "t=1,v1=x").getStatusCode())
        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
  }

  @Test
  void badSignatureAnswers400() {
    StripeWebhookController c =
        controller(mock(StripeWebhookService.class), mock(ProcessedEventRepository.class), SECRET);
    byte[] body =
        "{\"id\":\"evt_1\",\"type\":\"payment_intent.succeeded\"}".getBytes(StandardCharsets.UTF_8);
    assertThat(c.stripe(body, "t=" + NOW + ",v1=deadbeef").getStatusCode())
        .isEqualTo(HttpStatus.BAD_REQUEST);
  }

  @Test
  void validUnknownEventIsAcknowledgedAndRecorded() {
    StripeWebhookService webhooks = mock(StripeWebhookService.class);
    when(webhooks.handle(any())).thenReturn(false);
    ProcessedEventRepository processed = mock(ProcessedEventRepository.class);
    StripeWebhookController c = controller(webhooks, processed, SECRET);
    byte[] body =
        "{\"id\":\"evt_1\",\"type\":\"customer.created\",\"data\":{\"object\":{}}}"
            .getBytes(StandardCharsets.UTF_8);
    var response = c.stripe(body, signatureFor(body));
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).containsEntry("status", "ignored");
    verify(processed).save(any());
  }

  @Test
  void duplicateEventIsANoOp() {
    StripeWebhookService webhooks = mock(StripeWebhookService.class);
    ProcessedEventRepository processed = mock(ProcessedEventRepository.class);
    when(processed.existsById("evt_1")).thenReturn(true);
    StripeWebhookController c = controller(webhooks, processed, SECRET);
    byte[] body =
        "{\"id\":\"evt_1\",\"type\":\"payment_intent.succeeded\",\"data\":{\"object\":{}}}"
            .getBytes(StandardCharsets.UTF_8);
    var response = c.stripe(body, signatureFor(body));
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).containsEntry("status", "duplicate");
    verify(webhooks, never()).handle(any());
  }

  @Test
  void malformedJsonWithValidSignatureAnswers400() {
    StripeWebhookService webhooks = mock(StripeWebhookService.class);
    ProcessedEventRepository processed = mock(ProcessedEventRepository.class);
    StripeWebhookController c = controller(webhooks, processed, SECRET);
    byte[] body = "not json".getBytes(StandardCharsets.UTF_8);
    assertThat(c.stripe(body, signatureFor(body)).getStatusCode())
        .isEqualTo(HttpStatus.BAD_REQUEST);
  }
}
