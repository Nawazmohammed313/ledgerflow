package com.ledgerflow.app.kafka;

import com.ledgerflow.invoicing.InvoiceService;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Idempotent consumer: SUBSCRIPTION_CREATED triggers first-invoice generation. Deduplication is on
 * the Kafka record key / eventId via ProcessedEvent (see ProcessedEventRepository); a redelivery is
 * a no-op.
 *
 * <p>Malformed-payload policy (edge cases): a null/blank payload, a payload missing {@code
 * subscriptionId}/{@code amountCents}/{@code currency}, or a non-numeric amount is logged as an
 * error and skipped — it never throws out of the listener (a throw would retry / stall the
 * partition for a record that can never succeed) and never generates an invoice. Such a record
 * needs a producer-side fix; see docs/runbooks.md. An unknown event type is acknowledged and its
 * eventId recorded as processed, so it is not re-delivered forever; only SUBSCRIPTION_CREATED has a
 * side effect here.
 *
 * <p>Known limitation (documented, not hidden): the exists-check and the invoice generation are not
 * atomic, so two concurrent deliveries of the same eventId could both pass the check before either
 * records it. The ProcessedEvent primary key makes the second <i>record</i> fail, but the invoice
 * would already exist twice. In practice Kafka delivers to one consumer group member per partition,
 * so this needs a rebalance mid-processing to trigger; the fix is a unique constraint on the
 * invoice's source event id, tracked in EDGE_CASES.md.
 */
@Component
public class BillingEventConsumer {
  private static final Logger log = LoggerFactory.getLogger(BillingEventConsumer.class);
  private final InvoiceService invoices;
  private final ProcessedEventRepository processed;

  public BillingEventConsumer(InvoiceService invoices, ProcessedEventRepository processed) {
    this.invoices = invoices;
    this.processed = processed;
  }

  @KafkaListener(topics = "billing.events", groupId = "ledgerflow-invoicing")
  public void onBillingEvent(String payload) {
    if (payload == null || payload.isBlank()) {
      log.error("Empty billing event payload — skipping, no invoice generated");
      return;
    }
    // Payload is a minimal JSON envelope: {"eventId": "...", "type": "...",
    // "subscriptionId": "...", "amountCents": 4999, "currency": "USD"}
    // Parsed leniently here to keep the consumer free of a JSON framework
    // dependency in this module; see docs/architecture.md. Field
    // extraction returns Optional (Sonar: no null returns) — an absent
    // field is empty, never null.
    Optional<String> eventId = extract(payload, "eventId");
    if (eventId.isPresent() && processed.existsById(eventId.get())) {
      log.info("Duplicate billing event {} — skipping", eventId.get());
      return;
    }
    String type = extract(payload, "type").orElse(null);
    if (!"SUBSCRIPTION_CREATED".equals(type)) {
      log.info("Ignoring billing event type {} (eventId={})", type, eventId.orElse(null));
      eventId.ifPresent(id -> processed.save(new ProcessedEvent(id)));
      return;
    }
    Optional<String> subId = extract(payload, "subscriptionId");
    Optional<String> amountRaw = extract(payload, "amountCents");
    Optional<String> currency = extract(payload, "currency");
    if (subId.isEmpty() || amountRaw.isEmpty() || currency.isEmpty()) {
      log.error(
          "Malformed SUBSCRIPTION_CREATED event (eventId={}): missing subscriptionId, "
              + "amountCents or currency — skipping, no invoice generated",
          eventId.orElse(null));
      return;
    }
    final long amount;
    try {
      amount = Long.parseLong(amountRaw.get());
    } catch (NumberFormatException e) {
      log.error(
          "Malformed SUBSCRIPTION_CREATED event (eventId={}): amountCents '{}' is not a number "
              + "— skipping, no invoice generated",
          eventId.orElse(null),
          amountRaw.get());
      return;
    }
    invoices.generate(subId.get(), amount, currency.get());
    eventId.ifPresent(id -> processed.save(new ProcessedEvent(id)));
  }

  public static Optional<String> extract(String json, String field) {
    if (json == null) return Optional.empty();
    String needle = "\"" + field + "\":";
    int i = json.indexOf(needle);
    if (i < 0) return Optional.empty();
    int start = i + needle.length();
    while (start < json.length() && Character.isWhitespace(json.charAt(start))) start++;
    if (start >= json.length()) return Optional.empty();
    if (json.charAt(start) == '"') {
      int end = json.indexOf('"', start + 1);
      return end < 0 ? Optional.empty() : Optional.of(json.substring(start + 1, end));
    }
    int end = start;
    while (end < json.length() && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '-'))
      end++;
    return end == start ? Optional.empty() : Optional.of(json.substring(start, end));
  }
}
