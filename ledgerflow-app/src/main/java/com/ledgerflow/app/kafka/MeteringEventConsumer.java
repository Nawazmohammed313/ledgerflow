package com.ledgerflow.app.kafka;

import com.ledgerflow.app.platform.LedgerflowMetrics;
import com.ledgerflow.metering.MeteringService;
import com.ledgerflow.metering.UsageEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.retry.annotation.Backoff;
import org.springframework.stereotype.Component;

/**
 * Metering consumer with retry + DLQ. After 3 attempts the record goes to metering.usage.dlq for
 * inspection — a poison event never blocks the topic.
 *
 * <p>Split-shape gate (ADR 0011): this consumer is disabled when {@code
 * ledgerflow.metering.consumer.enabled=false}, which the split Compose override sets — in that
 * shape the metering service owns this consumer group instead. Both consumers must never run at
 * once.
 */
@Component
@ConditionalOnProperty(
    name = "ledgerflow.metering.consumer.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class MeteringEventConsumer {
  private static final Logger log = LoggerFactory.getLogger(MeteringEventConsumer.class);

  /** Retry policy, kept identical to MeteringUsageConsumer in metering-service (ADR 0011). */
  private static final String RETRY_ATTEMPTS = "3";

  private static final long RETRY_INITIAL_DELAY_MS = 1000;
  private static final double RETRY_BACKOFF_MULTIPLIER = 2.0;

  private final MeteringService metering;
  private final LedgerflowMetrics metrics;

  public MeteringEventConsumer(MeteringService metering, LedgerflowMetrics metrics) {
    this.metering = metering;
    this.metrics = metrics;
  }

  @RetryableTopic(
      attempts = RETRY_ATTEMPTS,
      backoff = @Backoff(delay = RETRY_INITIAL_DELAY_MS, multiplier = RETRY_BACKOFF_MULTIPLIER),
      dltTopicSuffix = ".dlq",
      autoCreateTopics = "true")
  @KafkaListener(topics = "metering.usage", groupId = "ledgerflow-metering")
  public void onUsageEvent(String payload) {
    String eventId = BillingEventConsumer.extract(payload, "eventId").orElse(null);
    String subId = BillingEventConsumer.extract(payload, "subscriptionId").orElse(null);
    String metric = BillingEventConsumer.extract(payload, "metric").orElse(null);
    long quantity =
        BillingEventConsumer.extract(payload, "quantity").map(Long::parseLong).orElse(0L);
    metering.ingest(new UsageEvent(eventId, subId, metric, quantity));
  }

  @DltHandler
  public void onDeadLetter(String payload) {
    metrics.dlqReceived();
    log.error("Usage event sent to DLQ, manual review required: {}", payload);
  }
}
