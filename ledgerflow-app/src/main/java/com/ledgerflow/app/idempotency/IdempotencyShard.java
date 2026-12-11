package com.ledgerflow.app.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Shard routing for the idempotency master (ADR 0017). An idempotency key belongs to exactly one
 * shard: {@code floorMod(first 4 bytes of SHA-256(scope + ":" + key), shardCount)}. The shard is
 * stable — the same key always routes to the same shard — so a sharded deployment can place each
 * shard on its own Postgres master and still answer replays from one row lookup.
 *
 * <p>Today there is one Postgres database, so all 16 shards live on the same master; the routing is
 * the concept being built (like Airbnb Orpheus's sharded master and Adyen's sharded accounting
 * clusters), not a claim of a multi-database deployment. What the shard key already buys on one
 * database: the lookup is (scope, shard, key) — an indexed point lookup — and the table is
 * partition-ready.
 */
public final class IdempotencyShard {
  /** Default shard count. Configurable via {@code ledgerflow.idempotency.shards}. */
  public static final int DEFAULT_SHARD_COUNT = 16;

  private IdempotencyShard() {}

  public static int shardFor(String scope, String key, int shardCount) {
    if (shardCount < 1) throw new IllegalArgumentException("shardCount must be >= 1");
    if (scope == null || key == null)
      throw new IllegalArgumentException("scope and key are required");
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest((scope + ":" + key).getBytes(StandardCharsets.UTF_8));
      int value =
          ((hash[0] & 0xFF) << 24)
              | ((hash[1] & 0xFF) << 16)
              | ((hash[2] & 0xFF) << 8)
              | (hash[3] & 0xFF);
      return Math.floorMod(value, shardCount);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }
}
