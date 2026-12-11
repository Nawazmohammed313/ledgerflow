package com.ledgerflow.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Dunning decisions (ADR 0016): hard declines exhaust immediately, soft failures retry on a bounded
 * schedule inside a 14-day window, and the 8th failure exhausts with the configured terminal
 * outcome.
 */
class DunningPolicyTest {
  private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");

  @Test
  void firstSoftFailureRetriesInOneHour() {
    DunningPolicy.DunningDecision d =
        DunningPolicy.evaluate(0, true, NOW, DunningSettings.defaults());
    assertThat(d.shouldRetry()).isTrue();
    assertThat(d.nextRetryAt()).isEqualTo(NOW.plus(Duration.ofHours(1)));
  }

  @Test
  void hardDeclineExhaustsImmediatelyEvenOnFirstAttempt() {
    DunningPolicy.DunningDecision d =
        DunningPolicy.evaluate(0, false, NOW, DunningSettings.defaults());
    assertThat(d.shouldRetry()).isFalse();
    assertThat(d.terminalOutcome()).isEqualTo(DunningTerminalOutcome.MARK_UNPAID);
    assertThat(d.nextRetryAt()).isNull();
  }

  @Test
  void eighthFailureExhausts() {
    DunningPolicy.DunningDecision d =
        DunningPolicy.evaluate(7, true, NOW, DunningSettings.defaults());
    assertThat(d.shouldRetry()).isTrue(); // the 8th retry is still scheduled
    DunningPolicy.DunningDecision exhausted =
        DunningPolicy.evaluate(8, true, NOW, DunningSettings.defaults());
    assertThat(exhausted.shouldRetry()).isFalse();
    assertThat(exhausted.terminalOutcome()).isEqualTo(DunningTerminalOutcome.MARK_UNPAID);
  }

  @Test
  void retryOutsideTheWindowExhausts() {
    DunningSettings tight =
        new DunningSettings(
            2, 1, List.of(Duration.ofHours(1), Duration.ofDays(2)), DunningTerminalOutcome.CANCEL);
    // Second retry (+2 days) would fall outside the 1-day window.
    DunningPolicy.DunningDecision d = DunningPolicy.evaluate(1, true, NOW, tight);
    assertThat(d.shouldRetry()).isFalse();
    assertThat(d.terminalOutcome()).isEqualTo(DunningTerminalOutcome.CANCEL);
  }

  @Test
  void customTerminalOutcomeIsHonoured() {
    DunningSettings settings =
        new DunningSettings(1, 14, List.of(Duration.ofHours(1)), DunningTerminalOutcome.PAUSE);
    DunningPolicy.DunningDecision d = DunningPolicy.evaluate(1, true, NOW, settings);
    assertThat(d.shouldRetry()).isFalse();
    assertThat(d.terminalOutcome()).isEqualTo(DunningTerminalOutcome.PAUSE);
  }
}
