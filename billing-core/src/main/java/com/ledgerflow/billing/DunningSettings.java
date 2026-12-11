package com.ledgerflow.billing;

import java.time.Duration;
import java.util.List;

/**
 * Dunning settings, modelled on Stripe's Smart Retries as published in Stripe's docs (see
 * docs/real-world-model.md): up to 8 retries within 2 weeks, and no retry at all on hard declines.
 * Two things are deliberately NOT Stripe's: the retry times are a fixed schedule in this codebase
 * (Stripe chooses them with a model — device-presentation signals, best local time — which a
 * portfolio project cannot reproduce), and the terminal outcome is a setting here rather than a
 * Dashboard toggle.
 */
public record DunningSettings(
    int maxAttempts,
    int windowDays,
    List<Duration> retryDelays,
    DunningTerminalOutcome terminalOutcome) {
  public DunningSettings {
    if (maxAttempts < 1) throw new IllegalArgumentException("maxAttempts must be >= 1");
    if (windowDays < 1) throw new IllegalArgumentException("windowDays must be >= 1");
    if (retryDelays == null || retryDelays.size() != maxAttempts) {
      throw new IllegalArgumentException("retryDelays must have exactly maxAttempts entries");
    }
    if (retryDelays.stream().anyMatch(d -> d == null || d.isNegative() || d.isZero())) {
      throw new IllegalArgumentException("retry delays must be positive");
    }
    if (terminalOutcome == null) throw new IllegalArgumentException("terminalOutcome is required");
  }

  /** Smart-Retries-shaped defaults: 8 attempts, inside a 14-day window. */
  public static DunningSettings defaults() {
    return new DunningSettings(
        8,
        14,
        List.of(
            Duration.ofHours(1),
            Duration.ofHours(6),
            Duration.ofDays(1),
            Duration.ofDays(2),
            Duration.ofDays(3),
            Duration.ofDays(5),
            Duration.ofDays(7),
            Duration.ofDays(10)),
        DunningTerminalOutcome.MARK_UNPAID);
  }
}
