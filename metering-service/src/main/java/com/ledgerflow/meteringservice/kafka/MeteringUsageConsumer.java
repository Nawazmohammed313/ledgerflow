package com.ledgerflow.meteringservice.kafka;

import com.ledgerflow.metering.MeteringService;
import com.ledgerflow.metering.UsageEvent;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.retry.annotation.Backoff;
import org.springframework.stereotype.Component;

/**
 * The metering service's Kafka consumer for {@code metering.usage}.
 *
 * <p>Semantics are identical to the in-app consumer this replaces in the split shape (ADR 0011): 3
 * attempts with exponential backoff, then the dead-letter topic {@code metering.usage.dlq} — a
 * poison event never blocks the topic. Same consumer group ({@code ledgerflow-metering}) as the
 * in-app consumer, so the two shapes can never both consume: the split Compose override disables
 * the in-app one.
 *
 * <p>The payload parsing here is intentionally self-contained (a small lenient field extractor, no
 * JSON framework dependency in this adapter). It duplicates the app's extractor rather than
 * depending on the app module — the service must not depend on the module it is split away from.
 * The extractor is covered by {@code MeteringUsageConsumerTest}.
 */
@Component
public class MeteringUsageConsumer {

  private static final Logger log = LoggerFactory.getLogger(MeteringUsageConsumer.class);

  /** Retry policy, kept identical to MeteringEventConsumer in ledgerflow-app (ADR 0011). */
  private static final String RETRY_ATTEMPTS = "3";

  private static final long RETRY_INITIAL_DELAY_MS = 1000;
  private static final double RETRY_BACKOFF_MULTIPLIER = 2.0;

  private final MeteringService metering;

  public MeteringUsageConsumer(MeteringService metering) {
    this.metering = metering;
  }

  @RetryableTopic(
      attempts = RETRY_ATTEMPTS,
      backoff = @Backoff(delay = RETRY_INITIAL_DELAY_MS, multiplier = RETRY_BACKOFF_MULTIPLIER),
      dltTopicSuffix = ".dlq",
      autoCreateTopics = "true")
  @KafkaListener(topics = "metering.usage", groupId = "ledgerflow-metering")
  public void onUsageEvent(String payload) {
    // Malformed payloads: log and skip, never throw out of the
    // listener for a record that can never succeed (a throw would
    // retry / stall the partition). A missing/invalid field is a
    // producer-side bug; see docs/runbooks.md.
    Optional<String> eventId = extract(payload, "eventId");
    Optional<String> subId = extract(payload, "subscriptionId");
    Optional<String> metric = extract(payload, "metric");
    Optional<String> quantityRaw = extract(payload, "quantity");
    if (eventId.isEmpty() || subId.isEmpty() || metric.isEmpty() || quantityRaw.isEmpty()) {
      log.error(
          "Malformed usage event — missing eventId, subscriptionId, metric or "
              + "quantity, skipping: {}",
          payload);
      return;
    }
    final long quantity;
    try {
      quantity = Long.parseLong(quantityRaw.get());
    } catch (NumberFormatException e) {
      log.error(
          "Malformed usage event — quantity '{}' is not a number, skipping: {}",
          quantityRaw.get(),
          payload);
      return;
    }
    metering.ingest(new UsageEvent(eventId.get(), subId.get(), metric.get(), quantity));
  }

  @DltHandler
  public void onDeadLetter(String payload) {
    log.error("Usage event sent to DLQ, manual review required: {}", payload);
  }

  /**
   * Lenient extraction of a top-level string/number field from a minimal JSON envelope. Returns an
   * empty Optional when the field is absent (Sonar: no null returns). Package-private for tests.
   */
  static Optional<String> extract(String json, String field) {
    if (json == null) {
      return Optional.empty();
    }
    String needle = "\"" + field + "\":";
    int i = json.indexOf(needle);
    if (i < 0) {
      return Optional.empty();
    }
    int start = i + needle.length();
    while (start < json.length() && Character.isWhitespace(json.charAt(start))) {
      start++;
    }
    if (start >= json.length()) {
      return Optional.empty();
    }
    if (json.charAt(start) == '"') {
      int end = json.indexOf('"', start + 1);
      return end < 0 ? Optional.empty() : Optional.of(json.substring(start + 1, end));
    }
    int end = start;
    while (end < json.length()
        && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '-')) {
      end++;
    }
    return end == start ? Optional.empty() : Optional.of(json.substring(start, end));
  }
}
