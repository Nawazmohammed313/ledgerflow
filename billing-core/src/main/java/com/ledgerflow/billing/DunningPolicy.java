package com.ledgerflow.billing;

import java.time.Instant;

/**
 * Pure dunning decision: given how many payment attempts have already failed and whether the latest
 * failure is retryable, decide the next step. No I/O, no Spring — unit-testable in isolation.
 *
 * <p>Rules, in order:
 *
 * <ol>
 *   <li><b>Hard decline ({@code retryable == false}) → exhausted immediately.</b> Retrying a
 *       lost/stolen card or an incorrect number cannot succeed and risks a second charge path doing
 *       work for nothing. This is the rule Stripe publishes for Smart Retries (no retry on hard
 *       declines) and the one Orpheus calls a correctness bug to get wrong: a retryable failure
 *       treated as permanent strands the subscription; a permanent failure treated as retryable
 *       burns retries and can double-charge.
 *   <li><b>Attempts exhausted ({@code attemptsSoFar >= maxAttempts}) → exhausted</b>, with the
 *       configured terminal outcome.
 *   <li><b>Next retry would fall outside the window → exhausted.</b> The 2-week window bounds the
 *       total dunning time even if attempts remain.
 *   <li>Otherwise → retry at {@code now + retryDelays[attemptsSoFar]}.
 * </ol>
 */
public final class DunningPolicy {
  private DunningPolicy() {}

  public static DunningDecision evaluate(
      int attemptsSoFar, boolean retryable, Instant now, DunningSettings settings) {
    if (!retryable) {
      return DunningDecision.exhausted(settings.terminalOutcome());
    }
    if (attemptsSoFar >= settings.maxAttempts()) {
      return DunningDecision.exhausted(settings.terminalOutcome());
    }
    Instant nextRetryAt = now.plus(settings.retryDelays().get(attemptsSoFar));
    Instant windowEnd = now.plus(java.time.Duration.ofDays(settings.windowDays()));
    if (nextRetryAt.isAfter(windowEnd)) {
      return DunningDecision.exhausted(settings.terminalOutcome());
    }
    return DunningDecision.retryAt(nextRetryAt);
  }

  public record DunningDecision(
      boolean shouldRetry, Instant nextRetryAt, DunningTerminalOutcome terminalOutcome) {
    static DunningDecision retryAt(Instant nextRetryAt) {
      return new DunningDecision(true, nextRetryAt, null);
    }

    static DunningDecision exhausted(DunningTerminalOutcome terminalOutcome) {
      return new DunningDecision(false, null, terminalOutcome);
    }
  }
}
