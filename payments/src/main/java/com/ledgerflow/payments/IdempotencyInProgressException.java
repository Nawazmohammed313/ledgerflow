package com.ledgerflow.payments;

/**
 * A twin request already holds a fresh IN_PROGRESS reservation for this key — answer 409 (retry
 * later), never run a second charge in parallel.
 */
public class IdempotencyInProgressException extends RuntimeException {
  public IdempotencyInProgressException(String message) {
    super(message);
  }
}
