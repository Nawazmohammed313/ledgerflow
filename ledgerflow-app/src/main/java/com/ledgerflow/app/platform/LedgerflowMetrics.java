package com.ledgerflow.app.platform;

import com.ledgerflow.app.outbox.OutboxRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * LedgerFlow Micrometer meters (ADR-0014, observability).
 *
 * <p>Tags are deliberately coarse — outcome only, never a tenant, subscription, or event id — so
 * cardinality stays bounded no matter how many customers the service has. The two gauges are the
 * ones the alerts fire on: unpublished-outbox depth and the age of the oldest unpublished row. Both
 * are computed from the repository on scrape, not cached, so a stuck relay shows up within one
 * scrape interval. HTTP, JVM, and Hikari meters come from Spring Boot / Micrometer automatically;
 * see {@code docs/observability.md} for the full list.
 */
@Component
public class LedgerflowMetrics {

  private final Counter outboxPublished;
  private final Counter outboxFailed;
  private final Counter dlqReceived;

  public LedgerflowMetrics(MeterRegistry registry, OutboxRepository outbox) {
    this.outboxPublished =
        Counter.builder("ledgerflow.outbox.published")
            .description("Outbox events successfully published to Kafka")
            .register(registry);
    this.outboxFailed =
        Counter.builder("ledgerflow.outbox.failed")
            .description("Outbox publish attempts that failed and will be retried")
            .register(registry);
    this.dlqReceived =
        Counter.builder("ledgerflow.dlq.received")
            .description("Events routed to a dead-letter topic")
            .register(registry);
    Gauge.builder("ledgerflow.outbox.unpublished", outbox, repo -> (double) repo.countUnpublished())
        .description("Outbox rows not yet published to Kafka")
        .register(registry);
    Gauge.builder(
            "ledgerflow.outbox.oldest_unpublished_age_seconds",
            outbox,
            repo -> oldestAgeSeconds(repo))
        .description("Age in seconds of the oldest unpublished outbox row (0 when none)")
        .register(registry);
  }

  public void outboxPublished() {
    outboxPublished.increment();
  }

  public void outboxFailed() {
    outboxFailed.increment();
  }

  public void dlqReceived() {
    dlqReceived.increment();
  }

  private static double oldestAgeSeconds(OutboxRepository outbox) {
    Instant oldest = outbox.oldestUnpublishedCreatedAt();
    if (oldest == null) {
      return 0;
    }
    return (double) Duration.between(oldest, Instant.now()).getSeconds();
  }
}
