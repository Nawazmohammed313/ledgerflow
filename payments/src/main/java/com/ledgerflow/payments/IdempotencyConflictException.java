package com.ledgerflow.payments;

/**
 * Same idempotency key reused for a different request — answer 409, never replay, never re-execute.
 */
public class IdempotencyConflictException extends RuntimeException {
  public IdempotencyConflictException(String message) {
    super(message);
  }
}
