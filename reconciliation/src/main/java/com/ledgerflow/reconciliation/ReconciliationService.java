package com.ledgerflow.reconciliation;

import com.ledgerflow.invoicing.Invoice;
import com.ledgerflow.invoicing.InvoiceRepository;
import com.ledgerflow.invoicing.InvoiceStatus;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Two-phase reconciliation (see ADR 0005). Phase 1 — exact: reference + amount + currency match an
 * OPEN invoice. Phase 2 — heuristic: amount within tolerance and value date within ±3 days, scored
 * on amount closeness + date closeness; threshold 0.80, otherwise exception.
 */
@Service
public class ReconciliationService {
  static final double HEURISTIC_THRESHOLD = 0.80;
  static final long AMOUNT_TOLERANCE_CENTS = 1;
  static final long DATE_WINDOW_DAYS = 3;

  private final ReconciliationRepository transactions;
  private final InvoiceRepository invoices;

  public ReconciliationService(ReconciliationRepository transactions, InvoiceRepository invoices) {
    this.transactions = transactions;
    this.invoices = invoices;
  }

  @Transactional
  public List<MatchResult> runForDate(LocalDate date) {
    List<BankTransaction> pending = transactions.findByStatus(BankTransaction.MatchStatus.PENDING);
    List<Invoice> open = invoices.findByStatus(InvoiceStatus.OPEN);
    List<MatchResult> results = new ArrayList<>();
    // Duplicate bank-feed rows and double-settlement guards, scoped to
    // this run: the open-invoice snapshot is fixed, so without these
    // two sets the same invoice could be "paid" twice in one run.
    Set<String> seenTransactionIds = new HashSet<>();
    Set<String> matchedInvoiceIds = new HashSet<>();
    for (BankTransaction txn : pending) {
      if (!seenTransactionIds.add(txn.getId())) {
        // Duplicate feed row: same bank transaction delivered twice.
        // The first row already settled (or excepted) it; the copy
        // goes to the exceptions queue for a human to confirm.
        txn.markException();
        transactions.save(txn);
        results.add(MatchResult.unmatched(txn.getId()));
        continue;
      }
      MatchResult result = match(txn, open);
      if (result.matched()) {
        if (!matchedInvoiceIds.add(result.invoiceId())) {
          // A second bank row for an invoice already settled in
          // this run: same invoice paid twice. Exception, not a
          // second PAID transition.
          txn.markException();
          transactions.save(txn);
          results.add(MatchResult.unmatched(txn.getId()));
          continue;
        }
        txn.markMatched(result.invoiceId(), result.score());
        invoices
            .findById(result.invoiceId())
            .ifPresent(
                inv -> {
                  if (inv.getStatus() == InvoiceStatus.OPEN) inv.transitionTo(InvoiceStatus.PAID);
                });
      } else {
        txn.markException();
      }
      transactions.save(txn);
      results.add(result);
    }
    return results;
  }

  MatchResult match(BankTransaction txn, List<Invoice> openInvoices) {
    // Phase 1: exact
    for (Invoice inv : openInvoices) {
      if (inv.getId().equals(txn.getReference())
          && inv.getAmountCents() == txn.getAmountCents()
          && inv.getCurrency().equals(txn.getCurrency())) {
        return new MatchResult(txn.getId(), inv.getId(), 1.0, MatchResult.MatchRule.EXACT, true);
      }
    }
    // Phase 2: heuristic
    MatchResult best = MatchResult.unmatched(txn.getId());
    for (Invoice inv : openInvoices) {
      if (!inv.getCurrency().equals(txn.getCurrency())) continue;
      long amountDiff = Math.abs(inv.getAmountCents() - txn.getAmountCents());
      if (amountDiff > AMOUNT_TOLERANCE_CENTS) continue;
      long dateDiff = Math.abs(ChronoUnit.DAYS.between(inv.getDueDate(), txn.getValueDate()));
      if (dateDiff > DATE_WINDOW_DAYS) continue;
      double score =
          0.6 * (1.0 - (double) amountDiff / (AMOUNT_TOLERANCE_CENTS + 1))
              + 0.4 * (1.0 - (double) dateDiff / (DATE_WINDOW_DAYS + 1));
      if (score > best.score()) {
        best =
            new MatchResult(
                txn.getId(), inv.getId(), score, MatchResult.MatchRule.HEURISTIC, false);
      }
    }
    if (best.score() >= HEURISTIC_THRESHOLD && best.invoiceId() != null) {
      return new MatchResult(
          txn.getId(), best.invoiceId(), best.score(), MatchResult.MatchRule.HEURISTIC, true);
    }
    return MatchResult.unmatched(txn.getId());
  }

  public List<BankTransaction> exceptions() {
    return transactions.findByStatus(BankTransaction.MatchStatus.EXCEPTION);
  }

  public double matchRate() {
    long total = transactions.count();
    if (total == 0) return 1.0;
    long matched = transactions.findByStatus(BankTransaction.MatchStatus.MATCHED).size();
    return (double) matched / total;
  }
}
