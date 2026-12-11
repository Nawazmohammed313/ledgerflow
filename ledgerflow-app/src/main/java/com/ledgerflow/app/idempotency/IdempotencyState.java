package com.ledgerflow.app.idempotency;

/** Lifecycle of a durable idempotency record (ADR 0017). */
public enum IdempotencyState {
  /** Reserved by Pre-RPC; the charge is in flight or was abandoned mid-flight. */
  IN_PROGRESS,
  /** The request completed (success or terminal failure); the response is stored for replays. */
  COMPLETED
}
