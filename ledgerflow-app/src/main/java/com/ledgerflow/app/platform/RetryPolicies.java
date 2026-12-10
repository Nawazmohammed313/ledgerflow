package com.ledgerflow.app.platform;

import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Retry timing for outbound calls (Kafka publish, downstream HTTP).
 *
 * <p>Exponential backoff with <em>full jitter</em>: the delay for attempt {@code n} is drawn
 * uniformly from {@code [0, min(max, base * 2^(n-1))]}. Full jitter (rather than a fixed backoff,
 * or jitter added on top of a fixed delay) is what stops a fleet of replicas that all failed at the
 * same instant from retrying in lockstep and re-overloading the dependency — the classic
 * thundering-herd failure. Pure static methods so the policy is unit-testable without Spring; the values are
 * wired into {@code KafkaPublishService} and {@code MeteringServiceClient} mirror these defaults.
 * (This service deliberately does not use Resilience4j -- see ADR-0014 and the hand-rolled
 * {@code ServiceCircuitBreaker}.)
 *
 * <p>Retries are only for transient failures. A retry must never be applied to a non-idempotent
 * write: every retried call in this codebase is either an idempotent Kafka publish (producer
 * idempotence on, keyed by aggregate id) or a read. See ADR-0014.
 */
public final class RetryPolicies {

  private RetryPolicies() {}

  /** Backoff for the given 1-based attempt, using thread-local randomness. */
  public static long nextDelayMillis(int attempt, long baseMillis, long maxMillis) {
    return nextDelayMillis(attempt, baseMillis, maxMillis, ThreadLocalRandom.current());
  }

  /** Backoff for the given 1-based attempt, with an injectable source of randomness (tests). */
  public static long nextDelayMillis(int attempt, long baseMillis, long maxMillis, Random random) {
    if (attempt < 1) {
      throw new IllegalArgumentException("attempt must be >= 1");
    }
    if (baseMillis < 0 || maxMillis < 0) {
      throw new IllegalArgumentException("baseMillis and maxMillis must be >= 0");
    }
    if (maxMillis == 0) {
      return 0;
    }
    long ceiling = baseMillis;
    for (int i = 1; i < attempt && ceiling < maxMillis; i++) {
      // Overflow-safe doubling: once ceiling passes half of max, the next
      // doubling would exceed max, so clamp directly instead of overflowing.
      ceiling = ceiling > maxMillis / 2 ? maxMillis : Math.min(maxMillis, ceiling * 2L);
    }
    ceiling = Math.min(ceiling, maxMillis);
    if (ceiling <= 0) {
      return 0;
    }
    // Full jitter: uniform in [0, ceiling]. A seeded Random makes this deterministic in tests.
    return random.nextLong(ceiling + 1);
  }

  /** HTTP statuses worth retrying: rate-limited, or a gateway/upstream failure. Never retry 4xx. */
  public static boolean isRetryableStatus(int status) {
    return status == 429 || status == 502 || status == 503 || status == 504;
  }
}
