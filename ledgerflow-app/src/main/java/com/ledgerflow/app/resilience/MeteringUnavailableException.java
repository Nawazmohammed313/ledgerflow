package com.ledgerflow.app.resilience;

/**
 * Thrown when the metering service cannot be reached (timeout, 5xx after retries, or circuit
 * breaker open). Callers must degrade — never fail a billing write because a metering read failed.
 * Mapped to HTTP 503 by {@code GlobalExceptionHandler}.
 */
public class MeteringUnavailableException extends RuntimeException {

  public MeteringUnavailableException(String message) {
    super(message);
  }

  public MeteringUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
