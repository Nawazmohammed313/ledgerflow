package com.ledgerflow.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ledgerflow.app.idempotency.IdempotencyRecord;
import com.ledgerflow.app.idempotency.IdempotencyRecordRepository;
import com.ledgerflow.app.idempotency.IdempotencyService;
import com.ledgerflow.app.web.IdempotencyFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Idempotency-Key enforcement at the filter layer: a replayed key returns the stored response
 * without re-running the controller, a key reused for a different request is a 409, and a Redis
 * outage falls back to the durable Postgres record. Requests without a key, and non-mutating
 * requests, pass through untouched.
 */
class IdempotencyFilterTest {

  private static final String SCOPE = "demo-tenant POST /api/v1/subscriptions";
  private static final String KEY = "key-1";
  private static final String BODY =
      "{\"customerId\":\"cust-1\",\"planCode\":\"starter\",\"quantity\":1}";

  private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
  private final ValueOperations<String, String> ops = mock(ValueOperations.class);
  private final IdempotencyRecordRepository records = mock(IdempotencyRecordRepository.class);
  private final IdempotencyFilter filter =
      new IdempotencyFilter(new IdempotencyService(redis), records);

  private String bodyKey() {
    return "idem:" + SCOPE + ":" + KEY;
  }

  private String fpKey() {
    return "idem-fp:" + SCOPE + ":" + KEY;
  }

  private String statusKey() {
    return "idem-status:" + SCOPE + ":" + KEY;
  }

  private String fingerprint() {
    return IdempotencyService.fingerprint("POST", "/api/v1/subscriptions", BODY);
  }

  private MockHttpServletRequest request(String method, String key) {
    MockHttpServletRequest req = new MockHttpServletRequest();
    req.setMethod(method);
    req.setRequestURI("/api/v1/subscriptions");
    req.setContent(BODY.getBytes(StandardCharsets.UTF_8));
    if (key != null) {
      req.addHeader("Idempotency-Key", key);
    }
    return req;
  }

  private FilterChain recordingChain(boolean[] ran, int status, String body) {
    return (request, response) -> {
      ran[0] = true;
      // doFilter hands us a plain ServletResponse; the status lives on the HTTP subtype.
      ((HttpServletResponse) response).setStatus(status);
      response.getWriter().write(body);
    };
  }

  @Test
  void requestWithoutKeyPassesThrough() throws Exception {
    when(redis.opsForValue()).thenReturn(ops);
    boolean[] ran = {false};
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter(request("POST", null), res, recordingChain(ran, 201, "{\"id\":\"sub_1\"}"));
    assertThat(ran[0]).isTrue();
    assertThat(res.getStatus()).isEqualTo(201);
    verify(redis, never()).opsForValue();
    verify(records, never()).save(any(IdempotencyRecord.class));
  }

  @Test
  void getRequestsAreIgnoredEvenWithAKey() throws Exception {
    when(redis.opsForValue()).thenReturn(ops);
    boolean[] ran = {false};
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter(request("GET", KEY), res, recordingChain(ran, 200, "[]"));
    assertThat(ran[0]).isTrue();
    verify(redis, never()).opsForValue();
  }

  @Test
  void firstRequestRunsAndStoresReplay() throws Exception {
    when(redis.opsForValue()).thenReturn(ops);
    when(records.findByScopeAndKey(SCOPE, KEY)).thenReturn(Optional.empty());
    boolean[] ran = {false};
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter(request("POST", KEY), res, recordingChain(ran, 201, "{\"id\":\"sub_1\"}"));

    assertThat(ran[0]).isTrue();
    assertThat(res.getStatus()).isEqualTo(201);
    assertThat(res.getContentAsString()).isEqualTo("{\"id\":\"sub_1\"}");
    verify(ops).set(eq(bodyKey()), eq("{\"id\":\"sub_1\"}"), eq(Duration.ofHours(24)));
    verify(ops).set(eq(fpKey()), eq(fingerprint()), eq(Duration.ofHours(24)));
    verify(ops).set(eq(statusKey()), eq("201"), eq(Duration.ofHours(24)));
    verify(records).save(any(IdempotencyRecord.class));
  }

  @Test
  void replayReturnsStoredResponseWithoutRunningTheController() throws Exception {
    when(redis.opsForValue()).thenReturn(ops);
    when(ops.get(bodyKey())).thenReturn("{\"id\":\"sub_1\"}");
    when(ops.get(fpKey())).thenReturn(fingerprint());
    when(ops.get(statusKey())).thenReturn("201");
    boolean[] ran = {false};
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter(request("POST", KEY), res, recordingChain(ran, 201, "{\"id\":\"sub_2\"}"));

    assertThat(ran[0]).isFalse();
    assertThat(res.getStatus()).isEqualTo(201);
    assertThat(res.getContentAsString()).isEqualTo("{\"id\":\"sub_1\"}");
  }

  @Test
  void keyReusedForADifferentRequestIsAConflict() throws Exception {
    when(redis.opsForValue()).thenReturn(ops);
    when(ops.get(bodyKey())).thenReturn("{\"id\":\"sub_1\"}");
    when(ops.get(fpKey())).thenReturn("a-completely-different-fingerprint");
    when(ops.get(statusKey())).thenReturn("201");
    boolean[] ran = {false};
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter(request("POST", KEY), res, recordingChain(ran, 201, "{\"id\":\"sub_2\"}"));

    assertThat(ran[0]).isFalse();
    assertThat(res.getStatus()).isEqualTo(409);
  }

  @Test
  void redisOutageFallsBackToTheDurablePostgresRecord() throws Exception {
    when(redis.opsForValue()).thenThrow(new RuntimeException("Redis down"));
    IdempotencyRecord record = new IdempotencyRecord(SCOPE, KEY, fingerprint());
    record.setResponseBody("{\"id\":\"sub_1\"}");
    record.setResponseStatus(201);
    when(records.findByScopeAndKey(SCOPE, KEY)).thenReturn(Optional.of(record));
    boolean[] ran = {false};
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter(request("POST", KEY), res, recordingChain(ran, 201, "{\"id\":\"sub_2\"}"));

    assertThat(ran[0]).isFalse();
    assertThat(res.getStatus()).isEqualTo(201);
    assertThat(res.getContentAsString()).isEqualTo("{\"id\":\"sub_1\"}");
  }
}
