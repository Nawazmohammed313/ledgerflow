package com.ledgerflow.ledger;

import jakarta.persistence.*;
import java.util.Objects;

/** One side of a double-entry posting. Exactly one of debit/credit is non-zero. */
@Embeddable
public class LedgerLine {
  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private LedgerAccount account;

  @Column(name = "debit_cents", nullable = false)
  private long debitCents;

  @Column(name = "credit_cents", nullable = false)
  private long creditCents;

  protected LedgerLine() {}

  public LedgerLine(LedgerAccount account, long debitCents, long creditCents) {
    if (debitCents < 0 || creditCents < 0)
      throw new IllegalArgumentException("amounts must be >= 0");
    if (debitCents > 0 && creditCents > 0)
      throw new IllegalArgumentException("a line cannot be both debit and credit");
    if (debitCents == 0 && creditCents == 0)
      throw new IllegalArgumentException("a line must move money");
    this.account = Objects.requireNonNull(account);
    this.debitCents = debitCents;
    this.creditCents = creditCents;
  }

  public LedgerAccount getAccount() {
    return account;
  }

  public long getDebitCents() {
    return debitCents;
  }

  public long getCreditCents() {
    return creditCents;
  }
}
