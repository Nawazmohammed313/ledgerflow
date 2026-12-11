package com.ledgerflow.app.web;

import com.ledgerflow.app.resilience.MeteringUnavailableException;
import com.ledgerflow.billing.IllegalStateTransitionException;
import com.ledgerflow.ledger.UnbalancedPostingException;
import com.ledgerflow.payments.IdempotencyConflictException;
import com.ledgerflow.payments.IdempotencyInProgressException;
import com.ledgerflow.payments.ProviderUnavailableException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Consistent error envelope: { "error": "..." }. */
@RestControllerAdvice
public class GlobalExceptionHandler {

  @ExceptionHandler(UnbalancedPostingException.class)
  public ResponseEntity<Map<String, String>> unbalanced(UnbalancedPostingException e) {
    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
        .body(Map.of("error", e.getMessage()));
  }

  @ExceptionHandler(IllegalStateTransitionException.class)
  public ResponseEntity<Map<String, String>> illegalTransition(IllegalStateTransitionException e) {
    return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
    // A lookup by id that finds nothing — including a lookup for a
    // subscription that belongs to another tenant — is 404, never
    // 400: the two cases are indistinguishable by design, so a
    // wrong-tenant id leaks no existence. See docs/security.md.
    if (e.getMessage() != null && e.getMessage().startsWith("unknown subscription")) {
      return ResponseEntity.status(HttpStatus.NOT_FOUND)
          .body(Map.of("error", "subscription not found"));
    }
    return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
  }

  @ExceptionHandler(MeteringUnavailableException.class)
  public ResponseEntity<Map<String, String>> meteringUnavailable(MeteringUnavailableException e) {
    // 503, not 500: the billing API is up; a downstream service is
    // not. Callers degrade (price from the last confirmed total)
    // instead of treating this as a billing failure.
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .body(Map.of("error", e.getMessage()));
  }

  @ExceptionHandler(IdempotencyConflictException.class)
  public ResponseEntity<Map<String, String>> idempotencyConflict(IdempotencyConflictException e) {
    // 409: the key was already used for a different request. Replaying the
    // old response would hide a client bug; re-executing could double-charge.
    return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
  }

  @ExceptionHandler(IdempotencyInProgressException.class)
  public ResponseEntity<Map<String, String>> idempotencyInProgress(
      IdempotencyInProgressException e) {
    // 409: a twin request holds this key right now. Retry later — never run
    // a second charge in parallel.
    return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
  }

  @ExceptionHandler(ProviderUnavailableException.class)
  public ResponseEntity<Map<String, String>> providerUnavailable(ProviderUnavailableException e) {
    // 503, not 500: the PSP is down (or timed out) after a status query + one
    // retry. The charge outcome is unknown — the idempotency key is what
    // makes the caller's retry safe.
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .body(Map.of("error", e.getMessage()));
  }
}
