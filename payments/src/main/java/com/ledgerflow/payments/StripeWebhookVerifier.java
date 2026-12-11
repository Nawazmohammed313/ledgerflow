package com.ledgerflow.payments;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Stripe webhook signature verification, following Stripe's published webhook docs (see
 * docs/real-world-model.md): the {@code Stripe-Signature} header carries {@code
 * t=<timestamp>,v1=<hmac>}, where the HMAC-SHA256 is computed over {@code "<timestamp>.<raw body>"}
 * with the endpoint's signing secret (the {@code whsec_…} secret). Verification runs on the <b>raw
 * body bytes</b>, before any JSON parsing — parsing first would let a re-serialised body pass with
 * a different signature.
 *
 * <p>Implemented with the JDK's {@code javax.crypto} only — no Stripe SDK is on the classpath
 * (there is no real Stripe integration; see ADR 0018). A real Stripe integration should use
 * Stripe's official library for this instead.
 */
public final class StripeWebhookVerifier {
  /** Stripe rejects signatures older than 5 minutes; so do we. */
  static final long TOLERANCE_SECONDS = 300;

  private StripeWebhookVerifier() {}

  /**
   * @param rawBody the exact request bytes, unparsed.
   * @param signatureHeader the {@code Stripe-Signature} header value, or null.
   * @param secret the endpoint signing secret (from the environment, never the repo).
   * @param nowEpochSeconds current time, for the timestamp tolerance check.
   * @return true only when the header parses, the timestamp is fresh, and the HMAC matches in
   *     constant time.
   */
  public static boolean verify(
      byte[] rawBody, String signatureHeader, String secret, long nowEpochSeconds) {
    if (rawBody == null || signatureHeader == null || secret == null || secret.isBlank()) {
      return false;
    }
    String timestamp = null;
    String expectedHmac = null;
    for (String part : signatureHeader.split(",")) {
      String[] kv = part.split("=", 2);
      if (kv.length != 2) continue;
      if ("t".equals(kv[0])) timestamp = kv[1];
      if ("v1".equals(kv[0])) expectedHmac = kv[1];
    }
    if (timestamp == null || expectedHmac == null) {
      return false;
    }
    long eventTime;
    try {
      eventTime = Long.parseLong(timestamp);
    } catch (NumberFormatException e) {
      return false;
    }
    if (Math.abs(nowEpochSeconds - eventTime) > TOLERANCE_SECONDS) {
      return false;
    }
    String signedPayload = timestamp + "." + new String(rawBody, StandardCharsets.UTF_8);
    String computed = hmacSha256Hex(signedPayload, secret);
    return MessageDigest.isEqual(
        computed.getBytes(StandardCharsets.UTF_8), expectedHmac.getBytes(StandardCharsets.UTF_8));
  }

  /** Overload for callers that already have "now". */
  public static boolean verify(byte[] rawBody, String signatureHeader, String secret) {
    return verify(rawBody, signatureHeader, secret, Instant.now().getEpochSecond());
  }

  /** HMAC-SHA256 hex, exposed for tests so they can build valid signatures. */
  public static String hmacSha256Hex(String payload, String secret) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
      StringBuilder hex = new StringBuilder(digest.length * 2);
      for (byte b : digest) {
        hex.append(String.format("%02x", b));
      }
      return hex.toString();
    } catch (NoSuchAlgorithmException | InvalidKeyException e) {
      throw new IllegalStateException("HmacSHA256 unavailable", e);
    }
  }
}
