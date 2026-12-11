package com.ledgerflow.payments;

/**
 * The idempotency store the Orpheus executor writes to. It is a port: the executor owns the Pre-RPC
 * / Post-RPC transaction boundary, and this store participates in those transactions
 * (implementations must NOT open their own — see {@link ShardedIdempotencyMaster} in
 * ledgerflow-app). The durable record is the source of truth for replay; a Redis fast path may sit
 * in front of it, but never instead of it.
 *
 * <p>Record lifecycle: {@code reserve} inserts IN_PROGRESS; {@code complete} marks it COMPLETED
 * with the stored response; {@code abandon} removes it, so a retry after a transient failure
 * re-executes cleanly instead of replaying a failure that never happened.
 */
public interface IdempotencyStore {
  /**
   * Pre-RPC reservation, inside the executor's Pre-RPC transaction.
   *
   * @return {@code NEW} when this key was first seen (the caller proceeds), or {@code REPLAY} with
   *     the stored response when the request already completed.
   * @throws IdempotencyConflictException when the key was already used for a different request
   *     (different fingerprint) — the caller must answer 409, never replay and never re-execute.
   * @throws IdempotencyInProgressException when a twin request holds a fresh IN_PROGRESS
   *     reservation — the caller must answer 409 (retry later), never run a second charge.
   */
  Reservation reserve(String scope, String key, String fingerprint);

  /** Post-RPC: mark the reservation COMPLETED and store the response for replays. */
  void complete(String scope, String key, String fingerprint, String responseJson, int httpStatus);

  /** The charge never reached a terminal outcome: drop the reservation so a retry re-executes. */
  void abandon(String scope, String key);

  record Reservation(Kind kind, String responseJson, int httpStatus) {
    public enum Kind {
      NEW,
      REPLAY
    }

    public static Reservation fresh() {
      return new Reservation(Kind.NEW, null, 0);
    }

    public static Reservation replay(String responseJson, int httpStatus) {
      return new Reservation(Kind.REPLAY, responseJson, httpStatus);
    }
  }
}
