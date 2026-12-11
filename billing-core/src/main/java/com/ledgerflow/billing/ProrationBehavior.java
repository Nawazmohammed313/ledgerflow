package com.ledgerflow.billing;

/**
 * What a mid-cycle plan change does about money, mirroring Stripe's {@code proration_behavior}
 * choice (see docs/real-world-model.md). The maths for IMMEDIATE already lived in {@link
 * ProrationService}; this enum makes the choice explicit instead of silently always prorating.
 */
public enum ProrationBehavior {
  /**
   * Credit the unused remainder of the old plan and charge the prorated remainder of the new plan
   * now. A net charge becomes an invoice line immediately; a net credit is a ledger credit, never
   * silently netted (see {@link ProrationService}).
   */
  IMMEDIATE,
  /**
   * No money moves now. The new plan is recorded as pending and takes effect at the next renewal
   * (the renewal job applies {@code pendingPlanCode} — that job does not exist yet, see ADR 0016,
   * so a NEXT_CYCLE change is recorded intent, not an applied change).
   */
  NEXT_CYCLE
}
