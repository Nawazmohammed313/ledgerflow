package com.ledgerflow.app.web;

import com.ledgerflow.app.idempotency.IdempotencyRecord;
import com.ledgerflow.app.idempotency.IdempotencyRecordRepository;
import com.ledgerflow.app.idempotency.IdempotencyService;
import com.ledgerflow.app.idempotency.IdempotencyShard;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;

/**
 * Idempotency-Key enforcement for mutating API calls (ADR 0004).
 *
 * <p>Applies to POST/PUT/PATCH/DELETE under {@code /api/v1/**} when the client sends an {@code
 * Idempotency-Key} header. Requests without the header pass through untouched (the key is opt-in,
 * so existing clients keep working). Behaviour:
 *
 * <ul>
 *   <li><b>First sight of a key:</b> the request runs normally; on a 2xx response the body, status
 *       and request fingerprint are stored in Redis (24h TTL) and as a durable {@link
 *       IdempotencyRecord} (unique on scope + key). Failed responses are not stored, so a failed
 *       attempt can be retried as a new request.
 *   <li><b>Replay, same request:</b> the stored response is returned with its original status and
 *       the controller never runs — a retried subscription create cannot create a second
 *       subscription.
 *   <li><b>Replay, different request:</b> same key but a different fingerprint (method + path +
 *       body) → 409 Conflict. Reusing a key for a different operation is a client bug, and silently
 *       replaying the old response would hide it.
 *   <li><b>Redis unavailable:</b> the durable Postgres record is the fallback for replay detection,
 *       so a cache flush or outage does not re-execute a request. If both stores are unavailable
 *       the request proceeds (fail open — availability of billing beats strict dedup, and the
 *       failure is logged).
 * </ul>
 *
 * <p>The fingerprint is SHA-256 over method + path + body ({@link IdempotencyService#fingerprint}).
 * The scope is {@code "<tenant> <METHOD> <path>"}: the tenant is part of the key, so a replay from
 * another tenant can never return the first tenant's stored response. The filter runs after {@link
 * TenantFilter} ({@code @Order(2)} vs {@code @Order(1)}), so the tenant is already resolved when
 * the scope is built.
 */
@Component
@Order(2)
public class IdempotencyFilter extends OncePerRequestFilter {
  private static final Logger log = LoggerFactory.getLogger(IdempotencyFilter.class);
  private static final int MAX_KEY_LENGTH = 200;
  private static final int MAX_BODY_BYTES = 1024 * 1024;

  /** Only 2xx responses are stored for replay; failures stay retryable. */
  private static final int SUCCESS_STATUS_MIN = 200;

  private static final int SUCCESS_STATUS_MAX = 300;

  private final IdempotencyService idempotency;
  private final IdempotencyRecordRepository records;

  public IdempotencyFilter(IdempotencyService idempotency, IdempotencyRecordRepository records) {
    this.idempotency = idempotency;
    this.records = records;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String method = request.getMethod();
    if (!isMutating(method) || !request.getRequestURI().startsWith("/api/v1/")) {
      chain.doFilter(request, response);
      return;
    }
    String key = request.getHeader("Idempotency-Key");
    if (key == null || key.isBlank()) {
      chain.doFilter(request, response);
      return;
    }
    if (key.length() > MAX_KEY_LENGTH) {
      response.sendError(
          HttpServletResponse.SC_BAD_REQUEST,
          "Idempotency-Key too long (max " + MAX_KEY_LENGTH + " chars)");
      return;
    }

    ContentCachingRequestWrapper wrappedRequest = new ContentCachingRequestWrapper(request);
    byte[] bodyBytes = wrappedRequest.getInputStream().readAllBytes();
    if (bodyBytes.length > MAX_BODY_BYTES) {
      response.sendError(
          HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE,
          "Request body too large for idempotent replay (max 1 MiB)");
      return;
    }
    String scope = TenantContext.get() + " " + method + " " + request.getRequestURI();
    String fingerprint =
        IdempotencyService.fingerprint(
            method, request.getRequestURI(), new String(bodyBytes, StandardCharsets.UTF_8));

    // Order matters: a key reused for a different request is a 409,
    // never a replay of the old response.
    if (fingerprintMismatch(scope, key, fingerprint)) {
      response.sendError(
          HttpServletResponse.SC_CONFLICT, "Idempotency-Key already used with a different request");
      return;
    }
    Optional<StoredResponse> replay = findReplay(scope, key, fingerprint);
    if (replay.isPresent()) {
      writeReplay(response, replay.get());
      return;
    }

    ContentCachingResponseWrapper wrappedResponse = new ContentCachingResponseWrapper(response);
    try {
      chain.doFilter(wrappedRequest, wrappedResponse);
      int status = wrappedResponse.getStatus();
      if (isSuccessStatus(status)) {
        String responseBody =
            new String(wrappedResponse.getContentAsByteArray(), StandardCharsets.UTF_8);
        storeReplay(scope, key, fingerprint, status, responseBody);
      }
    } finally {
      wrappedResponse.copyBodyToResponse();
    }
  }

  /** Returns the stored response with its original status, without running the controller. */
  private void writeReplay(HttpServletResponse response, StoredResponse stored) throws IOException {
    response.setStatus(stored.status());
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.getOutputStream().write(stored.body().getBytes(StandardCharsets.UTF_8));
  }

  private static boolean isSuccessStatus(int status) {
    return status >= SUCCESS_STATUS_MIN && status < SUCCESS_STATUS_MAX;
  }

  private boolean isMutating(String method) {
    return "POST".equals(method)
        || "PUT".equals(method)
        || "PATCH".equals(method)
        || "DELETE".equals(method);
  }

  /** Stored replay, or empty when this key has not been seen (or stores are down). */
  private Optional<StoredResponse> findReplay(String scope, String key, String fingerprint) {
    try {
      Optional<String> body = idempotency.findReplay(scope, key);
      if (body.isPresent()) {
        int status = idempotency.findStatus(scope, key).orElse(200);
        return Optional.of(new StoredResponse(status, body.get()));
      }
    } catch (Exception e) {
      log.warn(
          "Idempotency Redis lookup failed, falling back to Postgres (scope={}, key={})",
          scope,
          key,
          e);
    }
    try {
      return records
          .findByScopeAndKey(scope, key)
          .filter(r -> !IdempotencyService.isReplayConflict(r.getRequestFingerprint(), fingerprint))
          .map(
              r ->
                  new StoredResponse(
                      r.getResponseStatus(),
                      r.getResponseBody() == null ? "" : r.getResponseBody()));
    } catch (Exception e) {
      log.warn(
          "Idempotency Postgres lookup failed, proceeding without replay (scope={}, key={})",
          scope,
          key,
          e);
      return Optional.empty();
    }
  }

  /** True when a stored record (either store) proves this key was used for a different request. */
  private boolean fingerprintMismatch(String scope, String key, String fingerprint) {
    try {
      Optional<String> stored = idempotency.findFingerprint(scope, key);
      if (stored.isPresent()) {
        return IdempotencyService.isReplayConflict(stored.get(), fingerprint);
      }
    } catch (Exception e) {
      log.warn("Idempotency Redis fingerprint lookup failed (scope={}, key={})", scope, key, e);
    }
    try {
      return records
          .findByScopeAndKey(scope, key)
          .map(r -> IdempotencyService.isReplayConflict(r.getRequestFingerprint(), fingerprint))
          .orElse(false);
    } catch (Exception e) {
      log.warn("Idempotency Postgres fingerprint lookup failed (scope={}, key={})", scope, key, e);
      return false;
    }
  }

  /** Best-effort store: a bookkeeping failure must not fail a successful billing write. */
  private void storeReplay(String scope, String key, String fingerprint, int status, String body) {
    try {
      idempotency.store(scope, key, fingerprint, status, body);
    } catch (Exception e) {
      log.warn("Idempotency Redis store failed (scope={}, key={})", scope, key, e);
    }
    try {
      IdempotencyRecord record = new IdempotencyRecord(scope, key, fingerprint);
      record.setShardKey(IdempotencyShard.shardFor(scope, key, IdempotencyShard.DEFAULT_SHARD_COUNT));
      record.setResponseBody(body);
      record.setResponseStatus(status);
      records.save(record);
    } catch (Exception e) {
      // A unique-constraint violation here means a concurrent twin
      // request won the race; either copy is a valid replay source.
      log.warn("Idempotency Postgres store failed (scope={}, key={})", scope, key, e);
    }
  }

  private record StoredResponse(int status, String body) {}
}
