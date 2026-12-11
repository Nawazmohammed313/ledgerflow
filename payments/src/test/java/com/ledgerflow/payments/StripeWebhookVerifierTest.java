package com.ledgerflow.payments;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Stripe-Signature verification: raw-body HMAC, timestamp tolerance, constant-time compare. */
class StripeWebhookVerifierTest {
  private static final String SECRET = "whsec_test_secret";
  private static final long NOW = 1_766_000_000L;

  private String signatureFor(byte[] body, long timestamp) {
    String payload = timestamp + "." + new String(body, StandardCharsets.UTF_8);
    return "t=" + timestamp + ",v1=" + StripeWebhookVerifier.hmacSha256Hex(payload, SECRET);
  }

  @Test
  void validSignaturePasses() {
    byte[] body =
        "{\"id\":\"evt_1\",\"type\":\"payment_intent.succeeded\"}".getBytes(StandardCharsets.UTF_8);
    assertThat(StripeWebhookVerifier.verify(body, signatureFor(body, NOW), SECRET, NOW)).isTrue();
  }

  @Test
  void tamperedBodyFails() {
    byte[] body = "{\"id\":\"evt_1\"}".getBytes(StandardCharsets.UTF_8);
    byte[] tampered = "{\"id\":\"evt_2\"}".getBytes(StandardCharsets.UTF_8);
    assertThat(StripeWebhookVerifier.verify(tampered, signatureFor(body, NOW), SECRET, NOW))
        .isFalse();
  }

  @Test
  void staleTimestampFails() {
    byte[] body = "{\"id\":\"evt_1\"}".getBytes(StandardCharsets.UTF_8);
    assertThat(StripeWebhookVerifier.verify(body, signatureFor(body, NOW - 301), SECRET, NOW))
        .isFalse();
  }

  @Test
  void timestampAtTheToleranceEdgePasses() {
    byte[] body = "{\"id\":\"evt_1\"}".getBytes(StandardCharsets.UTF_8);
    assertThat(StripeWebhookVerifier.verify(body, signatureFor(body, NOW - 300), SECRET, NOW))
        .isTrue();
  }

  @Test
  void missingHeaderOrSecretFails() {
    byte[] body = "{\"id\":\"evt_1\"}".getBytes(StandardCharsets.UTF_8);
    assertThat(StripeWebhookVerifier.verify(body, null, SECRET, NOW)).isFalse();
    assertThat(StripeWebhookVerifier.verify(body, signatureFor(body, NOW), "", NOW)).isFalse();
    assertThat(StripeWebhookVerifier.verify(body, "t=123", SECRET, NOW)).isFalse();
  }
}
