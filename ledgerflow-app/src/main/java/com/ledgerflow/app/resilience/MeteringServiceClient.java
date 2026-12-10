package com.ledgerflow.app.resilience;

import org.springframework.beans.factory.annotation.Autowired;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * Billing → metering-service client (read-only).
 *
 * <p>Contract: the metering service owns usage data; this client is the only way billing code
 * learns a usage total. It never writes to metering — usage arrives at metering via its own REST
 * endpoint or via Kafka, never through a billing-side write.
 *
 * <p>Resilience, in order:
 *
 * <ol>
 *   <li>Circuit breaker first: while OPEN, fail fast without a network call ({@link
 *       MeteringUnavailableException}).
 *   <li>Timeouts: connect 500 ms, read 2 s by default. A slow metering service must fail fast, not
 *       hold a billing thread.
 *   <li>Retries: at most {@code maxRetries} retries, exponential backoff with jitter, on 5xx / I-O
 *       failures only. 4xx is a caller error and is never retried; a retry of a read is safe
 *       because reads have no effect.
 *   <li>One breaker outcome per logical call: success resets the breaker, exhaustion trips it.
 *       Individual attempts do not.
 * </ol>
 *
 * <p>No new dependency: {@link RestClient} with a {@link SimpleClientHttpRequestFactory} (JDK HTTP
 * client underneath) is all this needs. Configuration comes from {@code ledgerflow.metering.*} in
 * {@code application.yml} (env overridable); see ADR 0011.
 */
@Component
public class MeteringServiceClient {

  private static final Logger log = LoggerFactory.getLogger(MeteringServiceClient.class);

  private final RestClient restClient;
  private final ServiceCircuitBreaker breaker;
  private final int maxRetries;
  private final long backoffBaseMillis;
  private final String serviceToken;

    @Autowired
  public MeteringServiceClient(
      @Value("${ledgerflow.metering.base-url:http://localhost:8081}") String baseUrl,
      @Value("${ledgerflow.metering.connect-timeout-ms:500}") int connectTimeoutMs,
      @Value("${ledgerflow.metering.read-timeout-ms:2000}") int readTimeoutMs,
      @Value("${ledgerflow.metering.max-retries:2}") int maxRetries,
      @Value("${ledgerflow.metering.breaker.failure-threshold:5}") int failureThreshold,
      @Value("${ledgerflow.metering.breaker.open-seconds:30}") long openSeconds,
      @Value("${ledgerflow.metering.service-token:}") String serviceToken) {
    this(
        baseUrl,
        connectTimeoutMs,
        readTimeoutMs,
        maxRetries,
        new ServiceCircuitBreaker(failureThreshold, Duration.ofSeconds(openSeconds)),
        100L,
        serviceToken);
  }

  /** Test / standalone constructor: every knob is explicit, no Spring. */
  MeteringServiceClient(
      String baseUrl,
      int connectTimeoutMs,
      int readTimeoutMs,
      int maxRetries,
      ServiceCircuitBreaker breaker,
      long backoffBaseMillis,
      String serviceToken) {
    if (baseUrl == null || baseUrl.isBlank()) {
      throw new IllegalArgumentException("metering base-url must not be blank");
    }
    if (maxRetries < 0) {
      throw new IllegalArgumentException("maxRetries must be >= 0");
    }
    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(Duration.ofMillis(connectTimeoutMs));
    factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
    this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    this.breaker = breaker;
    this.maxRetries = maxRetries;
    this.backoffBaseMillis = backoffBaseMillis;
    this.serviceToken = serviceToken == null ? "" : serviceToken;
  }

  /**
   * Total recorded quantity for one subscription + metric.
   *
   * @throws IllegalArgumentException if the arguments are blank, or the metering service rejects
   *     the request (4xx — caller error, never retried).
   * @throws MeteringUnavailableException if metering is unreachable, returns 5xx after retries, or
   *     the circuit breaker is open. Callers must degrade on this exception.
   */
  public long totalUsage(String subscriptionId, String metric) {
    if (subscriptionId == null || subscriptionId.isBlank()) {
      throw new IllegalArgumentException("subscriptionId must not be blank");
    }
    if (metric == null || metric.isBlank()) {
      throw new IllegalArgumentException("metric must not be blank");
    }
    if (!breaker.allowRequest()) {
      throw new MeteringUnavailableException(
          "metering service circuit breaker is open (state=" + breaker.getState() + ")");
    }
    Exception lastFailure = null;
    for (int attempt = 0; attempt <= maxRetries; attempt++) {
      try {
        RestClient.RequestHeadersSpec<?> spec =
            restClient
                .get()
                .uri(
                    "/api/v1/metering/subscriptions/{id}/usage?metric={metric}",
                    subscriptionId,
                    metric);
        if (!serviceToken.isBlank()) {
          // Service-to-service auth (ADR 0011 addendum): the
          // metering service is internal-only and requires
          // the pre-shared X-Service-Token. Without it the
          // call is a 401 — which is a 4xx, so it is not
          // retried and does not trip the breaker.
          spec = spec.header("X-Service-Token", serviceToken);
        }
        Long total = spec.retrieve().body(Long.class);
        breaker.recordSuccess();
        return total == null ? 0L : total;
      } catch (HttpClientErrorException e) {
        // 4xx: our request is wrong. Retrying the same request
        // cannot help; do not count it against the breaker as a
        // service failure either — the service answered.
        throw new IllegalArgumentException(
            "metering service rejected usage query: HTTP " + e.getStatusCode(), e);
      } catch (HttpServerErrorException | ResourceAccessException e) {
        lastFailure = e;
        log.warn(
            "Metering service call failed (attempt {}/{}): {}",
            attempt + 1,
            maxRetries + 1,
            e.toString());
        if (attempt < maxRetries) {
          sleepWithBackoff(attempt);
        }
      }
    }
    breaker.recordFailure();
    throw new MeteringUnavailableException(
        "metering service unavailable after " + (maxRetries + 1) + " attempt(s)", lastFailure);
  }

  /** Visible for health/metrics: is the downstream currently trusted? */
  public ServiceCircuitBreaker.State getCircuitState() {
    return breaker.getState();
  }

  private void sleepWithBackoff(int attempt) {
    // Exponential backoff with full jitter: base * 2^attempt, then a
    // uniform draw in [0, that]. Jitter keeps a fleet of callers
    // from retrying in lockstep after the same outage.
    long ceiling = backoffBaseMillis * (1L << attempt);
    long sleepMs = ThreadLocalRandom.current().nextLong(ceiling + 1);
    try {
      Thread.sleep(sleepMs);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new MeteringUnavailableException("interrupted while backing off", e);
    }
  }
}
