package com.ledgerflow.app.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ledgerflow.payments.IdempotencyConflictException;
import com.ledgerflow.payments.IdempotencyInProgressException;
import com.ledgerflow.payments.IdempotencyStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Sharded idempotency master (ADR 0017): shard routing, reserve/replay/conflict/reclaim. */
@ExtendWith(MockitoExtension.class)
class ShardedIdempotencyMasterTest {
  @Mock IdempotencyRecordRepository records;
  @Mock IdempotencyService redis;

  private ShardedIdempotencyMaster master() {
    return master(Clock.systemUTC());
  }

  private ShardedIdempotencyMaster master(Clock clock) {
    // Lenient: complete()/abandon() never consult the Redis fast path,
    // so these defaults are unused in those tests.
    lenient().when(redis.findReplay(anyString(), anyString())).thenReturn(Optional.empty());
    lenient().when(redis.findFingerprint(anyString(), anyString())).thenReturn(Optional.empty());
    return new ShardedIdempotencyMaster(records, redis, 16, clock);
  }

  private IdempotencyRecord record(String fingerprint, IdempotencyState state) {
    IdempotencyRecord r = new IdempotencyRecord("scope", "key-1", fingerprint);
    r.setState(state);
    return r;
  }

  @Test
  void shardRoutingIsStableAndInRange() {
    int shard = IdempotencyShard.shardFor("scope", "key-1", 16);
    assertThat(shard).isBetween(0, 15);
    assertThat(IdempotencyShard.shardFor("scope", "key-1", 16)).isEqualTo(shard);
    Set<Integer> seen = new HashSet<>();
    for (int i = 0; i < 50; i++) {
      seen.add(IdempotencyShard.shardFor("scope", "key-" + i, 16));
    }
    assertThat(seen.size()).isGreaterThan(1); // keys spread across shards
  }

  @Test
  void reserveInsertsInProgressAndReturnsFresh() {
    when(records.findByScopeAndShardKeyAndKey(anyString(), anyInt(), anyString()))
        .thenReturn(Optional.empty());
    ArgumentCaptor<IdempotencyRecord> saved = ArgumentCaptor.forClass(IdempotencyRecord.class);
    when(records.save(any())).thenAnswer(inv -> inv.getArgument(0));
    IdempotencyStore.Reservation reservation = master().reserve("scope", "key-1", "fp-1");
    assertThat(reservation.kind()).isEqualTo(IdempotencyStore.Reservation.Kind.NEW);
    verify(records).save(saved.capture());
    assertThat(saved.getValue().getState()).isEqualTo(IdempotencyState.IN_PROGRESS);
    assertThat(saved.getValue().getShardKey())
        .isEqualTo(IdempotencyShard.shardFor("scope", "key-1", 16));
  }

  @Test
  void reserveOnCompletedReplaysWithoutTouchingTheDatabaseAgain() {
    IdempotencyRecord completed = record("fp-1", IdempotencyState.COMPLETED);
    completed.setResponseBody("{\"ok\":true}");
    completed.setResponseStatus(200);
    when(records.findByScopeAndShardKeyAndKey(anyString(), anyInt(), anyString()))
        .thenReturn(Optional.of(completed));
    IdempotencyStore.Reservation reservation = master().reserve("scope", "key-1", "fp-1");
    assertThat(reservation.kind()).isEqualTo(IdempotencyStore.Reservation.Kind.REPLAY);
    assertThat(reservation.responseJson()).isEqualTo("{\"ok\":true}");
    assertThat(reservation.httpStatus()).isEqualTo(200);
    verify(records, never()).save(any());
  }

  @Test
  void reserveWithDifferentFingerprintIsAConflict() {
    IdempotencyRecord completed = record("fp-other", IdempotencyState.COMPLETED);
    when(records.findByScopeAndShardKeyAndKey(anyString(), anyInt(), anyString()))
        .thenReturn(Optional.of(completed));
    assertThatThrownBy(() -> master().reserve("scope", "key-1", "fp-1"))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void reserveOnFreshInProgressIsRejected() {
    IdempotencyRecord inProgress = record("fp-1", IdempotencyState.IN_PROGRESS);
    when(records.findByScopeAndShardKeyAndKey(anyString(), anyInt(), anyString()))
        .thenReturn(Optional.of(inProgress));
    assertThatThrownBy(() -> master().reserve("scope", "key-1", "fp-1"))
        .isInstanceOf(IdempotencyInProgressException.class);
  }

  @Test
  void reserveOnStaleInProgressReclaims() {
    // The record was created "now" (real time); the master's clock is 11 minutes ahead,
    // so the 10-minute staleness threshold has passed.
    Clock future = Clock.fixed(Instant.now().plus(Duration.ofMinutes(11)), ZoneOffset.UTC);
    IdempotencyRecord stale = record("fp-1", IdempotencyState.IN_PROGRESS);
    when(records.findByScopeAndShardKeyAndKey(anyString(), anyInt(), anyString()))
        .thenReturn(Optional.of(stale));
    when(records.save(any())).thenAnswer(inv -> inv.getArgument(0));
    IdempotencyStore.Reservation reservation = master(future).reserve("scope", "key-1", "fp-1");
    assertThat(reservation.kind()).isEqualTo(IdempotencyStore.Reservation.Kind.NEW);
    verify(records).delete(stale);
  }

  @Test
  void redisReplayShortCircuitsTheDatabase() {
    ShardedIdempotencyMaster m = master();
    // Specific stubs after master(): they override the helper's empty defaults.
    when(redis.findReplay("scope", "key-1")).thenReturn(Optional.of("{\"ok\":true}"));
    when(redis.findStatus("scope", "key-1")).thenReturn(Optional.of(200));
    when(redis.findFingerprint("scope", "key-1")).thenReturn(Optional.of("fp-1"));
    IdempotencyStore.Reservation reservation = m.reserve("scope", "key-1", "fp-1");
    assertThat(reservation.kind()).isEqualTo(IdempotencyStore.Reservation.Kind.REPLAY);
    verify(records, never()).findByScopeAndShardKeyAndKey(anyString(), anyInt(), anyString());
  }

  @Test
  void completeMarksCompletedAndWritesRedis() {
    IdempotencyRecord inProgress = record("fp-1", IdempotencyState.IN_PROGRESS);
    when(records.findByScopeAndShardKeyAndKey(anyString(), anyInt(), anyString()))
        .thenReturn(Optional.of(inProgress));
    when(records.save(any())).thenAnswer(inv -> inv.getArgument(0));
    master().complete("scope", "key-1", "fp-1", "{\"ok\":true}", 200);
    assertThat(inProgress.getState()).isEqualTo(IdempotencyState.COMPLETED);
    assertThat(inProgress.getResponseBody()).isEqualTo("{\"ok\":true}");
    assertThat(inProgress.getResponseStatus()).isEqualTo(200);
    verify(redis).store("scope", "key-1", "fp-1", 200, "{\"ok\":true}");
  }

  @Test
  void abandonDeletesTheReservation() {
    master().abandon("scope", "key-1");
    verify(records)
        .deleteByScopeAndShardKeyAndKey(
            "scope", IdempotencyShard.shardFor("scope", "key-1", 16), "key-1");
  }
}
