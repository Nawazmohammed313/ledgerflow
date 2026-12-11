package com.ledgerflow.payments;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Deterministic demo PSP. Performs <b>no network I/O and moves no real money</b>: it answers from
 * the requested scenario and remembers completed charges by idempotency key, so a retried charge
 * returns the first result instead of charging twice — the same contract a real PSP's idempotency
 * key gives. This is the only provider wired in (see {@code
 * ledgerflow.payments.provider=simulated}); a real PSP would be a second {@link PaymentProvider}
 * implementation backed by that PSP's SDK, and this class would be deleted, not extended.
 *
 * <p>Scenarios ({@link PaymentChargeRequest#scenario()}):
 *
 * <ul>
 *   <li>{@code null} or {@code "success"} — charge succeeds.
 *   <li>{@code "insufficient_funds"} — soft decline (retryable).
 *   <li>{@code "lost_card"} — hard decline (never retry).
 *   <li>{@code "requires_action"} — customer authentication required (3-D Secure shape).
 *   <li>{@code "timeout"} — the PSP cannot be reached; throws {@link ProviderUnavailableException}
 *       so the executor's status-query-then-retry path runs.
 * </ul>
 */
@Component
public class SimulatedPaymentProvider implements PaymentProvider {
  private final Map<String, PaymentProviderResult> completed = new ConcurrentHashMap<>();

  @Override
  public PaymentProviderResult charge(PaymentChargeRequest request) {
    // Provider-side idempotency: the same key never charges twice.
    PaymentProviderResult existing = completed.get(request.idempotencyKey());
    if (existing != null) {
      return existing;
    }
    String scenario = request.scenario() == null ? "success" : request.scenario();
    PaymentProviderResult result =
        switch (scenario) {
          case "success" -> PaymentProviderResult.succeeded(referenceFor(request.idempotencyKey()));
          case "insufficient_funds" ->
              PaymentProviderResult.failed(PaymentDeclineCode.INSUFFICIENT_FUNDS);
          case "lost_card" -> PaymentProviderResult.failed(PaymentDeclineCode.LOST_CARD);
          case "requires_action" ->
              PaymentProviderResult.requiresAction("pi_sim_" + shortHash(request.idempotencyKey()));
          case "timeout" ->
              throw new ProviderUnavailableException(
                  "simulated PSP timeout for key " + request.idempotencyKey());
          default -> throw new IllegalArgumentException("unknown demo scenario: " + scenario);
        };
    // Only terminal outcomes are remembered: a REQUIRES_ACTION intent has not
    // settled yet, so a retry may still complete it.
    if (result.outcome() != PaymentProviderResult.Outcome.REQUIRES_ACTION) {
      completed.put(request.idempotencyKey(), result);
    }
    return result;
  }

  @Override
  public Optional<PaymentProviderResult> statusQuery(String idempotencyKey) {
    return Optional.ofNullable(completed.get(idempotencyKey));
  }

  private static String referenceFor(String idempotencyKey) {
    return "ch_sim_" + shortHash(idempotencyKey);
  }

  private static String shortHash(String value) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of()
          .formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)))
          .substring(0, 12);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }
}
