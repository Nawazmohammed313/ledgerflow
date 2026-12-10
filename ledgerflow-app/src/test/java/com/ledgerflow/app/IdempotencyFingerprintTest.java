package com.ledgerflow.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerflow.app.idempotency.IdempotencyService;
import org.junit.jupiter.api.Test;

/**
 * Idempotency-Key fingerprint edges: a replayed key with a different body is a 409 conflict, not a
 * replay and not a re-execution.
 */
class IdempotencyFingerprintTest {

  @Test
  void fingerprintIsDeterministic() {
    String a =
        IdempotencyService.fingerprint("POST", "/api/v1/subscriptions", "{\"plan\":\"pro\"}");
    String b =
        IdempotencyService.fingerprint("POST", "/api/v1/subscriptions", "{\"plan\":\"pro\"}");
    assertThat(a).isEqualTo(b).hasSize(64); // SHA-256 hex
  }

  @Test
  void fingerprintIsSensitiveToBodyPathAndMethod() {
    String base =
        IdempotencyService.fingerprint("POST", "/api/v1/subscriptions", "{\"plan\":\"pro\"}");
    assertThat(
            IdempotencyService.fingerprint("POST", "/api/v1/subscriptions", "{\"plan\":\"basic\"}"))
        .isNotEqualTo(base);
    assertThat(IdempotencyService.fingerprint("POST", "/api/v1/invoices", "{\"plan\":\"pro\"}"))
        .isNotEqualTo(base);
    assertThat(IdempotencyService.fingerprint("PUT", "/api/v1/subscriptions", "{\"plan\":\"pro\"}"))
        .isNotEqualTo(base);
  }

  @Test
  void sameFingerprintIsNotAConflict() {
    String fp = IdempotencyService.fingerprint("POST", "/api/v1/subscriptions", "{}");
    assertThat(IdempotencyService.isReplayConflict(fp, fp)).isFalse();
  }

  @Test
  void differentFingerprintIsAConflict() {
    String stored =
        IdempotencyService.fingerprint("POST", "/api/v1/subscriptions", "{\"plan\":\"pro\"}");
    String replay =
        IdempotencyService.fingerprint("POST", "/api/v1/subscriptions", "{\"plan\":\"basic\"}");
    assertThat(IdempotencyService.isReplayConflict(stored, replay)).isTrue();
  }

  @Test
  void nullFingerprintNeverConflicts() {
    // Unknown fingerprint fails open to a replay (the key still
    // dedups); it must never produce a false 409.
    assertThat(IdempotencyService.isReplayConflict(null, "abc")).isFalse();
    assertThat(IdempotencyService.isReplayConflict("abc", null)).isFalse();
    assertThat(IdempotencyService.isReplayConflict(null, null)).isFalse();
  }
}
