package com.ledgerflow.ledger;

public class UnbalancedPostingException extends IllegalArgumentException {
  public UnbalancedPostingException(long debits, long credits) {
    super("Unbalanced posting: debits=" + debits + " cents, credits=" + credits + " cents");
  }
}
