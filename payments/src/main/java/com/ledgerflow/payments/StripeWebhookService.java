package com.ledgerflow.payments;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Webhook fulfilment (ADR 0018): turn verified Stripe events into local state changes. Webhooks are
 * at-least-once, unordered and untrusted until verified — verification happens in the controller
 * ({@link StripeWebhookVerifier}) and dedupe on {@code event.id} happens before this service is
 * called, so by the time an event reaches here it is verified and first-seen. Every handler below
 * is idempotent anyway (a second delivery of {@code payment_intent.succeeded} for an already-PAID
 * invoice is a no-op), because dedupe is a safety net, not the only guard.
 *
 * <p>Only two event types are handled; anything else is acknowledged and ignored, exactly like the
 * Kafka consumer's unknown-type policy — an event type we do not understand must not fail the
 * webhook (Stripe would retry it for 3 days).
 */
@Service
public class StripeWebhookService {
  private static final Logger log = LoggerFactory.getLogger(StripeWebhookService.class);

  private final PaymentService payments;

  public StripeWebhookService(PaymentService payments) {
    this.payments = payments;
  }

  /**
   * Handle one verified, first-seen event. Returns true when the event type is known (even when
   * fulfilment itself was a no-op, e.g. an already-paid invoice), false for unknown types.
   */
  public boolean handle(StripeWebhookEvent event) {
    return switch (event.type()) {
      case "payment_intent.succeeded" -> {
        StripeWebhookEvent.ObjectData object = event.data().object();
        if (object == null
            || object.id() == null
            || object.amount() == null
            || object.currency() == null) {
          log.warn(
              "payment_intent.succeeded event {} is missing object fields — ignoring", event.id());
          yield false;
        }
        yield payments.fulfilFromWebhook(
            object.id(), object.amount(), object.currency().toUpperCase());
      }
      case "payment_intent.payment_failed" -> {
        StripeWebhookEvent.ObjectData object = event.data().object();
        if (object == null || object.id() == null) {
          log.warn(
              "payment_intent.payment_failed event {} is missing object fields — ignoring",
              event.id());
          yield false;
        }
        PaymentDeclineCode code = declineCodeOf(object);
        yield payments.recordFailureFromWebhook(object.id(), code);
      }
      default -> {
        log.info("Ignoring webhook event type {} (eventId={})", event.type(), event.id());
        yield false;
      }
    };
  }

  private static PaymentDeclineCode declineCodeOf(StripeWebhookEvent.ObjectData object) {
    if (object.lastPaymentError() == null || object.lastPaymentError().declineCode() == null) {
      return PaymentDeclineCode.UNKNOWN;
    }
    return switch (object.lastPaymentError().declineCode()) {
      case "lost_card" -> PaymentDeclineCode.LOST_CARD;
      case "stolen_card" -> PaymentDeclineCode.STOLEN_CARD;
      case "incorrect_number" -> PaymentDeclineCode.INCORRECT_NUMBER;
      case "expired_card" -> PaymentDeclineCode.EXPIRED_CARD;
      case "incorrect_cvc" -> PaymentDeclineCode.INVALID_CVC;
      case "fraudulent" -> PaymentDeclineCode.FRAUD_SUSPECTED;
      case "card_declined" -> PaymentDeclineCode.CARD_DECLINED;
      case "do_not_honor" -> PaymentDeclineCode.DO_NOT_HONOR;
      case "insufficient_funds" -> PaymentDeclineCode.INSUFFICIENT_FUNDS;
      case "authentication_required" -> PaymentDeclineCode.AUTHENTICATION_REQUIRED;
      case "processing_error" -> PaymentDeclineCode.PROCESSING_ERROR;
      case "rate_limit" -> PaymentDeclineCode.RATE_LIMITED;
      default -> PaymentDeclineCode.UNKNOWN;
    };
  }

  /**
   * The Stripe event envelope, parsed leniently: unknown fields are ignored, so a new Stripe API
   * version adding fields cannot break parsing. Amounts are in the smallest currency unit (cents
   * for USD), exactly like our own money model.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record StripeWebhookEvent(String id, String type, Data data) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Data(@JsonProperty("object") ObjectData object) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ObjectData(
        String id,
        Long amount,
        String currency,
        @JsonProperty("last_payment_error") LastPaymentError lastPaymentError) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LastPaymentError(@JsonProperty("decline_code") String declineCode) {}
  }
}
