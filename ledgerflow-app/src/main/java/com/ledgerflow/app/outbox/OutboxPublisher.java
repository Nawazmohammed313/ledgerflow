package com.ledgerflow.app.outbox;

import com.ledgerflow.app.platform.KafkaPublishService;
import com.ledgerflow.app.platform.LedgerflowMetrics;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional-outbox relay (ADR 0003, ADR-0010). Polls unpublished rows, sends them to Kafka via
 * {@link KafkaPublishService} (circuit breaker + bounded retries), then marks them published.
 * At-least-once: a crash between send and mark causes a redelivery, which consumers deduplicate on
 * eventId. A failed publish increments the row's attempt counter and records the error; the row
 * stays unpublished and is retried on the next poll — rows are never auto-deleted or
 * auto-dead-lettered, so a stuck relay is visible in the outbox-lag gauge and health indicator
 * instead of silently dropping events.
 */
@Component
public class OutboxPublisher {
  private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
  private final OutboxRepository repository;
  private final KafkaPublishService publisher;
  private final LedgerflowMetrics metrics;

  public OutboxPublisher(
      OutboxRepository repository, KafkaPublishService publisher, LedgerflowMetrics metrics) {
    this.repository = repository;
    this.publisher = publisher;
    this.metrics = metrics;
  }

  @Scheduled(fixedDelayString = "${ledgerflow.outbox.poll-ms:1000}")
  @Transactional
  public void publishPending() {
    List<OutboxEvent> batch = repository.findUnpublishedBatch();
    for (OutboxEvent event : batch) {
      try {
        if (publisher.publish(event.getTopic(), event.getAggregateId(), event.getPayload())) {
          event.markPublished();
          repository.save(event);
          metrics.outboxPublished();
        } else {
          event.recordFailedAttempt("publish returned false (breaker open or send failed)");
          repository.save(event);
          metrics.outboxFailed();
        }
      } catch (Exception e) {
        log.warn(
            "Failed to publish outbox event {} ({}); will retry",
            event.getId(),
            event.getEventType(),
            e);
        event.recordFailedAttempt(e.getMessage());
        repository.save(event);
        metrics.outboxFailed();
      }
    }
  }
}
