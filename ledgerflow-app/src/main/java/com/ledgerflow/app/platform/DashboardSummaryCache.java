package com.ledgerflow.app.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerflow.app.web.DashboardController.DashboardSummary;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Redis cache for the dashboard summary (ADR-0014, caching).
 *
 * <p>The summary aggregates across subscriptions, plans, invoices, and the reconciliation
 * exceptions queue — several indexed queries, but still the most expensive read the dashboard
 * makes, and the dashboard polls it. A 30-second TTL bounds the staleness: MRR shown can lag
 * reality by at most 30 s, which is acceptable for a summary, and the cache key is a single
 * well-known key (no per-tenant fan-out to invalidate). Invalidation is by TTL only; there is no
 * explicit invalidation call, because no single write owns the summary.
 *
 * <p>What is <em>not</em> cached, deliberately: ledger balances, the hash-chain verification, and
 * any single-subscription read. Money reads are always computed from Postgres; a stale balance
 * would be a correctness bug, not a performance trade-off. Redis is a cache here, never a source of
 * truth: any Redis failure falls back to computing the summary directly (fail open for a read
 * cache), and the failure is logged so a dead Redis does not hide silently.
 */
@Component
public class DashboardSummaryCache {

  static final String KEY = "dashboard:summary:v1";
  static final Duration TTL = Duration.ofSeconds(30);

  private static final Logger log = LoggerFactory.getLogger(DashboardSummaryCache.class);

  private final StringRedisTemplate redis;
  private final ObjectMapper mapper;

  public DashboardSummaryCache(StringRedisTemplate redis, ObjectMapper mapper) {
    this.redis = redis;
    this.mapper = mapper;
  }

  public Optional<DashboardSummary> get() {
    try {
      String json = redis.opsForValue().get(KEY);
      if (json == null) {
        return Optional.empty();
      }
      return Optional.of(mapper.readValue(json, DashboardSummary.class));
    } catch (Exception e) {
      log.warn("Dashboard summary cache read failed, computing directly", e);
      return Optional.empty();
    }
  }

  public void put(DashboardSummary summary) {
    try {
      redis.opsForValue().set(KEY, mapper.writeValueAsString(summary), TTL);
    } catch (Exception e) {
      log.warn("Dashboard summary cache write failed, continuing without cache", e);
    }
  }

  public void invalidate() {
    try {
      redis.delete(KEY);
    } catch (Exception e) {
      log.warn("Dashboard summary cache invalidate failed", e);
    }
  }
}
