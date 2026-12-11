package com.ledgerflow.app.idempotency;

import com.ledgerflow.payments.IdempotencyConflictException;
import com.ledgerflow.payments.IdempotencyInProgressException;
import com.ledgerflow.payments.IdempotencyStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * The sharded idempotency master (ADR 0017): the durable {@link IdempotencyStore} behind the
 * Orpheus executor. Idempotency keys are stored in Postgres with a shard key; the unique constraint
 * is the correctness backstop and a saved response is replayed on duplicate.
 *
 * <p>Two rules from Airbnb's Orpheus post, applied here:
 *
 * <ul>
 *   <li><b>Idempotency tables are always read/written on the master, never a replica</b> — replica
 *       lag alone can cause a double charge. This deployment has one Postgres (the master); if read
 *       replicas are added later, this class must keep using the primary datasource.
 *   <li><b>The store never opens its own transaction.</b> These methods run inside the executor's
 *       Pre/Post-RPC transaction, so the reservation and the application's own writes commit
 *       together (no {@code @Transactional} here — the default REQUIRED propagation joins the
 *       caller's transaction).
 * </ul>
 *
 * <p>Redis stays the fast path for replays (24 h TTL, as before); Postgres is the durable guard. A
 * reservation left IN_PROGRESS longer than {@link #STALE_AFTER} (a crashed executor, a request that
 * never reached Post-RPC) is reclaimed by the next reserve for the same key.
 */
@Service
public class ShardedIdempotencyMaster implements IdempotencyStore {
  private static final Logger log = LoggerFactory.getLogger(ShardedIdempotencyMaster.class);
  static final Duration STALE_AFTER = Duration.ofMinutes(10);

  private final IdempotencyRecordRepository records;
  private final IdempotencyService redis;
  private final int shardCount;
  private final Clock clock;

  public ShardedIdempotencyMaster(
      IdempotencyRecordRepository records,
      IdempotencyService redis,
      @Value("${ledgerflow.idempotency.shards:16}") int shardCount) {
    this(records, redis, shardCount, Clock.systemUTC());
  }

  /** Test seam: a fixed clock makes the staleness reclaim deterministic. */
  ShardedIdempotencyMaster(
      IdempotencyRecordRepository records, IdempotencyService redis, int shardCount, Clock clock) {
    this.records = records;
    this.redis = redis;
    this.shardCount = shardCount;
    this.clock = clock;
  }

  @Override
  public Reservation reserve(String scope, String key, String fingerprint) {
    // Fast path: a completed key replays from Redis without touching Postgres.
    Optional<Reservation> redisReplay = replayFromRedis(scope, key, fingerprint);
    if (redisReplay.isPresent()) {
      return redisReplay.get();
    }
    int shard = IdempotencyShard.shardFor(scope, key, shardCount);
    Optional<IdempotencyRecord> existing = records.findByScopeAndShardKeyAndKey(scope, shard, key);
    if (existing.isPresent()) {
      return handleExisting(existing.get(), scope, key, fingerprint, shard);
    }
    try {
      insertInProgress(scope, shard, key, fingerprint);
      return Reservation.fresh();
    } catch (DataIntegrityViolationException e) {
      // A concurrent twin won the insert race: re-read and decide from its row.
      log.debug("Idempotency insert race for scope={} key={} — re-reading", scope, key);
      return records
          .findByScopeAndShardKeyAndKey(scope, shard, key)
          .map(found -> handleExisting(found, scope, key, fingerprint, shard))
          .orElseThrow(() -> e);
    }
  }

  private Reservation handleExisting(
      IdempotencyRecord found, String scope, String key, String fingerprint, int shard) {
    if (found.getState() == IdempotencyState.COMPLETED) {
      if (IdempotencyService.isReplayConflict(found.getRequestFingerprint(), fingerprint)) {
        throw new IdempotencyConflictException(
            "Idempotency-Key already used with a different request (scope=" + scope + ")");
      }
      return Reservation.replay(
          found.getResponseBody() == null ? "" : found.getResponseBody(),
          found.getResponseStatus());
    }
    // IN_PROGRESS: fresh means a twin request is running; stale means its owner died.
    if (found.getCreatedAt().isBefore(Instant.now(clock).minus(STALE_AFTER))) {
      log.info("Reclaiming stale idempotency reservation (scope={}, key={})", scope, key);
      records.delete(found);
      insertInProgress(scope, shard, key, fingerprint);
      return Reservation.fresh();
    }
    throw new IdempotencyInProgressException(
        "Idempotency-Key is already in use by a request in progress (scope=" + scope + ")");
  }

  private void insertInProgress(String scope, int shard, String key, String fingerprint) {
    IdempotencyRecord record = new IdempotencyRecord(scope, key, fingerprint);
    record.setShardKey(shard);
    record.setState(IdempotencyState.IN_PROGRESS);
    records.save(record);
  }

  private Optional<Reservation> replayFromRedis(String scope, String key, String fingerprint) {
    try {
      Optional<String> storedFingerprint = redis.findFingerprint(scope, key);
      if (storedFingerprint.isPresent()
          && IdempotencyService.isReplayConflict(storedFingerprint.get(), fingerprint)) {
        throw new IdempotencyConflictException(
            "Idempotency-Key already used with a different request (scope=" + scope + ")");
      }
      Optional<String> body = redis.findReplay(scope, key);
      if (body.isPresent()) {
        int status = redis.findStatus(scope, key).orElse(200);
        return Optional.of(Reservation.replay(body.get(), status));
      }
    } catch (IdempotencyConflictException e) {
      throw e;
    } catch (RuntimeException e) {
      // Redis is a cache, not the guard: fall through to Postgres.
      log.warn("Idempotency Redis lookup failed, falling back to Postgres (scope={})", scope, e);
    }
    return Optional.empty();
  }

  @Override
  public void complete(
      String scope, String key, String fingerprint, String responseJson, int httpStatus) {
    int shard = IdempotencyShard.shardFor(scope, key, shardCount);
    IdempotencyRecord record =
        records
            .findByScopeAndShardKeyAndKey(scope, shard, key)
            .orElseGet(
                () -> {
                  // Defensive: the Pre-RPC reservation should always exist. If it does
                  // not (e.g. the row was reclaimed mid-flight), recreate it completed
                  // so the replay still works.
                  IdempotencyRecord created = new IdempotencyRecord(scope, key, fingerprint);
                  created.setShardKey(shard);
                  return created;
                });
    record.setState(IdempotencyState.COMPLETED);
    record.setResponseBody(responseJson);
    record.setResponseStatus(httpStatus);
    records.save(record);
    try {
      redis.store(scope, key, record.getRequestFingerprint(), httpStatus, responseJson);
    } catch (RuntimeException e) {
      log.warn("Idempotency Redis store failed (scope={})", scope, e);
    }
  }

  @Override
  public void abandon(String scope, String key) {
    int shard = IdempotencyShard.shardFor(scope, key, shardCount);
    records.deleteByScopeAndShardKeyAndKey(scope, shard, key);
  }
}
