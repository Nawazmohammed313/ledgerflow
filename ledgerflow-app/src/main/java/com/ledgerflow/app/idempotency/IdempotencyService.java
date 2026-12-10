package com.ledgerflow.app.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Idempotency-Key handling (ADR 0004). Redis is the fast path (24h TTL); the DB unique constraint
 * is the durable guard. A replay returns the stored response body + status; a replay with a
 * different request fingerprint returns 409.
 *
 * <p>This class holds the cache logic; the durable record lives in IdempotencyRecord (same
 * package). The filter that wires it all together is {@code
 * com.ledgerflow.app.web.IdempotencyFilter}.
 */
@Service
public class IdempotencyService {
  private static final Duration TTL = Duration.ofHours(24);
  private final StringRedisTemplate redis;

  public IdempotencyService(StringRedisTemplate redis) {
    this.redis = redis;
  }

  public Optional<String> findReplay(String scope, String key) {
    return Optional.ofNullable(redis.opsForValue().get(cacheKey(scope, key)));
  }

  /** Request fingerprint stored alongside the response (see {@link #fingerprint}). */
  public Optional<String> findFingerprint(String scope, String key) {
    return Optional.ofNullable(redis.opsForValue().get(fingerprintKey(scope, key)));
  }

  /** HTTP status stored alongside the response, so a replay answers with it. */
  public Optional<Integer> findStatus(String scope, String key) {
    String raw = redis.opsForValue().get(statusKey(scope, key));
    if (raw == null) return Optional.empty();
    try {
      return Optional.of(Integer.parseInt(raw));
    } catch (NumberFormatException e) {
      return Optional.empty();
    }
  }

  public void store(String scope, String key, String responseJson) {
    redis.opsForValue().set(cacheKey(scope, key), responseJson, TTL);
  }

  /** Full store: response body + request fingerprint + HTTP status, one TTL. */
  public void store(String scope, String key, String fingerprint, int status, String responseJson) {
    redis.opsForValue().set(cacheKey(scope, key), responseJson, TTL);
    redis.opsForValue().set(fingerprintKey(scope, key), fingerprint, TTL);
    redis.opsForValue().set(statusKey(scope, key), Integer.toString(status), TTL);
  }

  /**
   * Request fingerprint: SHA-256 of method + path + body. The fingerprint is stored in Redis
   * alongside the response (see {@link #findFingerprint}) and in the durable {@link
   * IdempotencyRecord}, so a replay of the same Idempotency-Key with a <i>different</i> body can be
   * told apart from a true retry (see {@link #isReplayConflict}).
   */
  public static String fingerprint(String method, String path, String body) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      String canonical = method + "\n" + path + "\n" + (body == null ? "" : body);
      return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  /**
   * True when a replayed Idempotency-Key carries a different request than the one first stored —
   * the caller must answer 409 Conflict, not replay the stored response and not execute the new
   * request. A null fingerprint on either side means "unknown": fail open to a replay (the key
   * itself still dedups), never to a false 409.
   */
  public static boolean isReplayConflict(String storedFingerprint, String candidateFingerprint) {
    if (storedFingerprint == null || candidateFingerprint == null) return false;
    return !storedFingerprint.equals(candidateFingerprint);
  }

  private String cacheKey(String scope, String key) {
    return "idem:" + scope + ":" + key;
  }

  private String fingerprintKey(String scope, String key) {
    return "idem-fp:" + scope + ":" + key;
  }

  private String statusKey(String scope, String key) {
    return "idem-status:" + scope + ":" + key;
  }
}
