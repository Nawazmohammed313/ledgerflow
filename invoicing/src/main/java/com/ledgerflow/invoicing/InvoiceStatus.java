package com.ledgerflow.invoicing;

import java.util.EnumSet;
import java.util.Set;

public enum InvoiceStatus {
  DRAFT,
  OPEN,
  PAID,
  VOID;

  public Set<InvoiceStatus> allowedTransitions() {
    return switch (this) {
      case DRAFT -> EnumSet.of(OPEN, VOID);
      case OPEN -> EnumSet.of(PAID, VOID);
      case PAID, VOID -> EnumSet.noneOf(InvoiceStatus.class);
    };
  }

  public boolean canTransitionTo(InvoiceStatus target) {
    return allowedTransitions().contains(target);
  }
}
