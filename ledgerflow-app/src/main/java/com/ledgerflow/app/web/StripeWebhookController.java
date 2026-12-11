package com.ledgerflow.app.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerflow.app.kafka.ProcessedEvent;
import com.ledgerflow.app.kafka.ProcessedEventRepository;
import com.ledgerflow.payments.StripeWebhookService;
import com.ledgerflow.payments.StripeWebhookService.StripeWebhookEvent;
import com.ledgerflow.payments.StripeWebhookVerifier;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Stripe webhook endpoint (ADR 0018). No Bearer token is required here — Stripe cannot carry one —
 * the {@code Stripe-Signature} HMAC is the authentication, and the path is permitAll in {@code
 * SecurityConfig} for exactly that reason. The endpoint answers 200 for every verified event
 * (handled, duplicate, or unknown type) so Stripe stops retrying; 400 for a bad signature or an
 * unparsable body; 503 while no webhook secret is configured.
 *
 * <p>Ordering of the guards matters: verify the signature on the raw body <i>before</i> parsing
 * anything, then dedupe on {@code event.id} via {@code processed_events}, then fulfil. A
 * redelivered webhook is a no-op, exactly like a redelivered Kafka event.
 */
@RestController
@RequestMapping("/api/v1/webhooks")
@Tag(name = "Webhooks")
public class StripeWebhookController {
  private static final Logger log = LoggerFactory.getLogger(StripeWebhookController.class);

  private final StripeWebhookService webhooks;
  private final ProcessedEventRepository processed;
  private final ObjectMapper mapper;
  private final String secret;

  public StripeWebhookController(
      StripeWebhookService webhooks,
      ProcessedEventRepository processed,
      ObjectMapper mapper,
      @Value("${ledgerflow.stripe.webhook-secret:}") String secret) {
    this.webhooks = webhooks;
    this.processed = processed;
    this.mapper = mapper;
    this.secret = secret;
  }

  @Operation(
      summary = "Stripe webhook",
      description =
          "Verified with the Stripe-Signature HMAC on the raw body, deduped on event.id, then"
              + " fulfilled (payment_intent.succeeded pays the invoice;"
              + " payment_intent.payment_failed records the decline). No Bearer token: the"
              + " signature is the authentication.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Handled, duplicate, or unknown event type"),
    @ApiResponse(responseCode = "400", description = "Bad signature or unparsable event"),
    @ApiResponse(responseCode = "503", description = "No webhook secret configured")
  })
  @PostMapping("/stripe")
  public ResponseEntity<Map<String, Object>> stripe(
      @RequestBody byte[] rawBody,
      @RequestHeader(value = "Stripe-Signature", required = false) String signature) {
    if (secret == null || secret.isBlank()) {
      // No real Stripe account is wired (ADR 0018): refuse rather than accept
      // unverifiable events.
      return ResponseEntity.status(503).body(Map.of("error", "stripe webhook not configured"));
    }
    if (!StripeWebhookVerifier.verify(rawBody, signature, secret)) {
      log.warn("Rejected Stripe webhook with an invalid signature");
      return ResponseEntity.badRequest().body(Map.of("error", "invalid webhook signature"));
    }
    StripeWebhookEvent event;
    try {
      event = mapper.readValue(rawBody, StripeWebhookEvent.class);
    } catch (Exception e) {
      log.warn("Rejected Stripe webhook with an unparsable body: {}", e.getMessage());
      return ResponseEntity.badRequest().body(Map.of("error", "malformed webhook event"));
    }
    if (event.id() == null || event.type() == null) {
      return ResponseEntity.badRequest().body(Map.of("error", "webhook event needs id and type"));
    }
    if (processed.existsById(event.id())) {
      return ResponseEntity.ok(Map.of("status", "duplicate"));
    }
    boolean handled = webhooks.handle(event);
    processed.save(new ProcessedEvent(event.id()));
    return ResponseEntity.ok(Map.of("status", handled ? "handled" : "ignored"));
  }
}
