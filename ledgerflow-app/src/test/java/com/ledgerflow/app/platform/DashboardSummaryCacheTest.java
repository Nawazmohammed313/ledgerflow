package com.ledgerflow.app.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerflow.app.web.DashboardController.DashboardSummary;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/**
 * Dashboard summary cache (ADR-0014): hit/miss round-trip, Redis-down fail-open on read and write.
 * Written in a VM without Java/Maven — run {@code mvn test} before claiming a green build.
 */
@ExtendWith(MockitoExtension.class)
class DashboardSummaryCacheTest {

  @Mock StringRedisTemplate redis;

  @Mock ValueOperations<String, String> ops;

  private final ObjectMapper mapper = new ObjectMapper();

  private DashboardSummaryCache cache() {
    when(redis.opsForValue()).thenReturn(ops);
    return new DashboardSummaryCache(redis, mapper);
  }

  private DashboardSummary summary() {
    return new DashboardSummary(5, 4999, 2, 0, 0.98, null);
  }

  @Test
  void missReturnsEmpty() {
    when(ops.get(anyString())).thenReturn(null);
    assertTrue(cache().get().isEmpty());
  }

  @Test
  void putThenGetRoundTrips() throws Exception {
    String[] stored = new String[1];
    when(ops.get(anyString())).thenAnswer(inv -> stored[0]);
    org.mockito.Mockito.doAnswer(
            inv -> {
              stored[0] = inv.getArgument(1);
              return null;
            })
        .when(ops)
        .set(anyString(), anyString(), any(Duration.class));

    DashboardSummaryCache c = cache();
    c.put(summary());
    Optional<DashboardSummary> got = c.get();

    assertTrue(got.isPresent());
    assertEquals(summary(), got.get());
    verify(ops).set(eq(DashboardSummaryCache.KEY), anyString(), eq(DashboardSummaryCache.TTL));
  }

  @Test
  void redisDownOnReadFailsOpenToEmpty() {
    when(ops.get(anyString())).thenThrow(new RuntimeException("redis down"));
    assertTrue(cache().get().isEmpty(), "a cache failure must not fail the read");
  }

  @Test
  void redisDownOnWriteDoesNotThrow() {
    org.mockito.Mockito.doThrow(new RuntimeException("redis down"))
        .when(ops)
        .set(anyString(), anyString(), any(Duration.class));
    cache().put(summary()); // must not throw
  }

  @Test
  void malformedCachedJsonIsTreatedAsMiss() {
    when(ops.get(anyString())).thenReturn("{not json");
    assertTrue(cache().get().isEmpty());
  }
}
