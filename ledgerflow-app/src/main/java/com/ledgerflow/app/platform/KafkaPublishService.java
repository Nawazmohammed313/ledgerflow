package com.ledgerflow.app.platform;

import org.springframework.beans.factory.annotation.Autowired;
import com.ledgerflow.app.resilience.ServiceCircuitBreaker;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

/**
 * Kafka publish behind the codebase's circuit breaker (ADR-0014, reliability).
 *
 * <p>Deliberately uses the existing hand-rolled {@link ServiceCircuitBreaker} — the same breaker
 * the metering-service client uses — rather than introducing Resilience4j for one call site. The
 * breaker contract is identical in shape: {@code allowRequest()} fails fast while the broker is
 * down, one outcome is recorded per logical publish (not per retry attempt), and the half-open
 * probe is a single publish. Retries inside one publish use {@link
 * RetryPolicies#nextDelayMillis(int, long, long)} (exponential backoff with full jitter), mirroring
 * {@code MeteringServiceClient}.
 *
 * <p>Used by the outbox relay. The return value is the relay's signal: {@code false} means "leave
 * the row unpublished and try again next poll" — the data is durable in Postgres, so waiting is the
 * safe state. Delivery stays at-least-once: a crash between the broker ack and marking the row
 * published causes a redelivery, which consumers deduplicate on {@code eventId} (ADR-0003/0004).
 */
@Service
public class KafkaPublishService {

  private static final Logger log = LoggerFactory.getLogger(KafkaPublishService.class);

  private final KafkaTemplate<String, String> kafka;
  private final ServiceCircuitBreaker breaker;
  private final int maxRetries;
  private final long backoffBaseMillis;

    @Autowired
  public KafkaPublishService(
      KafkaTemplate<String, String> kafka,
      @Value("${ledgerflow.kafka-publish.max-retries:2}") int maxRetries,
      @Value("${ledgerflow.kafka-publish.breaker.failure-threshold:5}") int failureThreshold,
      @Value("${ledgerflow.kafka-publish.breaker.open-seconds:30}") long openSeconds) {
    this(
        kafka,
        maxRetries,
        new ServiceCircuitBreaker(failureThreshold, Duration.ofSeconds(openSeconds)),
        100L);
  }

  /** Test constructor: every knob is explicit, no Spring. */
  KafkaPublishService(
      KafkaTemplate<String, String> kafka,
      int maxRetries,
      ServiceCircuitBreaker breaker,
      long backoffBaseMillis) {
    this.kafka = kafka;
    this.maxRetries = maxRetries;
    this.breaker = breaker;
    this.backoffBaseMillis = backoffBaseMillis;
  }

  /** Publishes one outbox payload. Returns false when the row must stay unpublished. */
  public boolean publish(String topic, String key, String payload) {
    if (!breaker.allowRequest()) {
      log.warn(
          "Kafka publish circuit breaker is open (state={}); event stays in outbox",
          breaker.getState());
      return false;
    }
    Exception lastFailure = null;
    for (int attempt = 0; attempt <= maxRetries; attempt++) {
      try {
        kafka.send(topic, key, payload).get(10, TimeUnit.SECONDS);
        breaker.recordSuccess();
        return true;
      } catch (Exception e) {
        lastFailure = e;
        log.warn(
            "Kafka publish failed (topic={}, attempt {}/{}): {}",
            topic,
            attempt + 1,
            maxRetries + 1,
            e.toString());
        if (attempt < maxRetries) {
          sleepWithBackoff(attempt + 1);
        }
      }
    }
    breaker.recordFailure();
    log.warn(
        "Kafka publish failed after {} attempt(s); event stays in outbox: {}",
        maxRetries + 1,
        lastFailure == null ? "unknown" : lastFailure.toString());
    return false;
  }

  /** Visible for health/metrics: is the broker currently trusted? */
  public ServiceCircuitBreaker.State getCircuitState() {
    return breaker.getState();
  }

  private void sleepWithBackoff(int attempt) {
    try {
      Thread.sleep(RetryPolicies.nextDelayMillis(attempt, backoffBaseMillis, 10_000L));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
