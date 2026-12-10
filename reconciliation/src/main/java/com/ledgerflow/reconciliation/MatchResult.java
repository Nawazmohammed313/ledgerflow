package com.ledgerflow.reconciliation;

/** Outcome of matching one bank transaction. Never auto-match below threshold. */
public record MatchResult(
    String bankTransactionId,
    String invoiceId, // null when unmatched
    double score, // 0.0–1.0
    MatchRule rule, // which phase produced the match
    boolean matched) {
  public enum MatchRule {
    EXACT,
    HEURISTIC,
    NONE
  }

  public static MatchResult unmatched(String txnId) {
    return new MatchResult(txnId, null, 0.0, MatchRule.NONE, false);
  }
}
