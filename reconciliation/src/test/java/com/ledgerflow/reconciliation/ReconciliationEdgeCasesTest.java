package com.ledgerflow.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.ledgerflow.invoicing.Invoice;
import com.ledgerflow.invoicing.InvoiceRepository;
import com.ledgerflow.invoicing.InvoiceStatus;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Reconciliation edges: duplicate feed rows, same invoice paid twice, currency mismatch, the exact
 * 0.80 threshold, zero amounts, missing settlement / missing ledger charge, null references.
 */
@ExtendWith(MockitoExtension.class)
class ReconciliationEdgeCasesTest {
  @Mock ReconciliationRepository transactions;
  @Mock InvoiceRepository invoices;

  private ReconciliationService service() {
    return new ReconciliationService(transactions, invoices);
  }

  private Invoice openInvoice(long cents, String currency, LocalDate due) {
    Invoice inv = new Invoice("sub_demo_001", cents, currency, due);
    // The service only ever sees OPEN invoices (it queries findByStatus(OPEN)
    // and only marks OPEN ones PAID), so the fixture must be OPEN too.
    inv.transitionTo(InvoiceStatus.OPEN);
    return inv;
  }

  @Test
  void duplicateBankFeedRowGoesToException() {
    Invoice inv = openInvoice(9998, "USD", LocalDate.of(2026, 12, 15));
    BankTransaction first =
        new BankTransaction(
            "txn_dup", inv.getId(), 9998, "USD", LocalDate.of(2026, 12, 2), "Demo Acme Corp");
    BankTransaction copy =
        new BankTransaction(
            "txn_dup", inv.getId(), 9998, "USD", LocalDate.of(2026, 12, 2), "Demo Acme Corp");
    when(transactions.findByStatus(BankTransaction.MatchStatus.PENDING))
        .thenReturn(List.of(first, copy));
    when(invoices.findByStatus(InvoiceStatus.OPEN)).thenReturn(List.of(inv));
    when(invoices.findById(inv.getId())).thenReturn(Optional.of(inv));

    List<MatchResult> results = service().runForDate(LocalDate.of(2026, 12, 3));
    assertThat(results).hasSize(2);
    assertThat(results.get(0).matched()).isTrue();
    assertThat(results.get(1).matched()).isFalse();
    assertThat(first.getStatus()).isEqualTo(BankTransaction.MatchStatus.MATCHED);
    assertThat(copy.getStatus()).isEqualTo(BankTransaction.MatchStatus.EXCEPTION);
  }

  @Test
  void sameInvoicePaidTwiceByTwoDifferentBankRowsGoesToException() {
    Invoice inv = openInvoice(5000, "USD", LocalDate.of(2026, 12, 2));
    BankTransaction a =
        new BankTransaction("txn_a", inv.getId(), 5000, "USD", LocalDate.of(2026, 12, 2), "Acme");
    BankTransaction b =
        new BankTransaction("txn_b", inv.getId(), 5000, "USD", LocalDate.of(2026, 12, 2), "Acme");
    when(transactions.findByStatus(BankTransaction.MatchStatus.PENDING)).thenReturn(List.of(a, b));
    when(invoices.findByStatus(InvoiceStatus.OPEN)).thenReturn(List.of(inv));
    when(invoices.findById(inv.getId())).thenReturn(Optional.of(inv));

    List<MatchResult> results = service().runForDate(LocalDate.of(2026, 12, 3));
    assertThat(results.get(0).matched()).isTrue();
    assertThat(results.get(1).matched()).isFalse();
    assertThat(b.getStatus()).isEqualTo(BankTransaction.MatchStatus.EXCEPTION);
    assertThat(inv.getStatus()).isEqualTo(InvoiceStatus.PAID);
  }

  @Test
  void currencyMismatchGoesToException() {
    Invoice inv = openInvoice(5000, "USD", LocalDate.of(2026, 12, 2));
    BankTransaction txn =
        new BankTransaction("txn_eur", inv.getId(), 5000, "EUR", LocalDate.of(2026, 12, 2), "Acme");
    MatchResult result = service().match(txn, List.of(inv));
    assertThat(result.matched()).isFalse();
  }

  @Test
  void heuristicScoreExactlyAtThresholdMatches() {
    // amountDiff 0, dateDiff 2: 0.6*1 + 0.4*(1 - 2/4) = 0.80 exactly.
    Invoice inv = openInvoice(5000, "USD", LocalDate.of(2026, 12, 2));
    BankTransaction txn =
        new BankTransaction("txn_t", "TRUNCATED", 5000, "USD", LocalDate.of(2026, 12, 4), "Acme");
    MatchResult result = service().match(txn, List.of(inv));
    assertThat(result.matched()).isTrue();
    assertThat(result.rule()).isEqualTo(MatchResult.MatchRule.HEURISTIC);
    assertThat(result.score()).isEqualTo(0.80);
  }

  @Test
  void heuristicJustBelowThresholdGoesToException() {
    // amountDiff 0, dateDiff 3: 0.6 + 0.4*(1 - 3/4) = 0.70 < 0.80.
    Invoice inv = openInvoice(5000, "USD", LocalDate.of(2026, 12, 2));
    BankTransaction txn =
        new BankTransaction("txn_t3", "TRUNCATED", 5000, "USD", LocalDate.of(2026, 12, 5), "Acme");
    assertThat(service().match(txn, List.of(inv)).matched()).isFalse();
  }

  @Test
  void oneCentDifferenceNeverReachesThreshold() {
    // amountDiff 1, dateDiff 0: 0.6*(1 - 1/2) + 0.4 = 0.70. The 1-cent
    // tolerance admits the candidate, the 0.80 threshold rejects it.
    Invoice inv = openInvoice(5000, "USD", LocalDate.of(2026, 12, 2));
    BankTransaction txn =
        new BankTransaction("txn_fee", "TRUNCATED", 4999, "USD", LocalDate.of(2026, 12, 2), "Acme");
    MatchResult result = service().match(txn, List.of(inv));
    assertThat(result.matched()).isFalse();
    assertThat(result.score()).isZero();
  }

  @Test
  void zeroAmountInvoiceMatchesZeroBankTransaction() {
    Invoice inv = openInvoice(0, "USD", LocalDate.of(2026, 12, 2));
    BankTransaction txn =
        new BankTransaction("txn_zero", inv.getId(), 0, "USD", LocalDate.of(2026, 12, 2), "Acme");
    MatchResult result = service().match(txn, List.of(inv));
    assertThat(result.matched()).isTrue();
    assertThat(result.rule()).isEqualTo(MatchResult.MatchRule.EXACT);
  }

  @Test
  void nullReferenceDoesNotThrow() {
    Invoice inv = openInvoice(5000, "USD", LocalDate.of(2026, 12, 2));
    BankTransaction txn =
        new BankTransaction("txn_null", null, 5000, "USD", LocalDate.of(2026, 12, 20), "Acme");
    assertThat(service().match(txn, List.of(inv)).matched()).isFalse();
  }

  @Test
  void missingSettlementGoesToExceptionAndMissingLedgerChargeLeavesInvoiceOpen() {
    // No open invoices at all: a bank transaction has nothing to settle.
    BankTransaction txn =
        new BankTransaction(
            "txn_orphan", "INV-GONE", 2500, "USD", LocalDate.of(2026, 12, 3), "Unknown");
    when(transactions.findByStatus(BankTransaction.MatchStatus.PENDING)).thenReturn(List.of(txn));
    when(invoices.findByStatus(InvoiceStatus.OPEN)).thenReturn(List.of());
    List<MatchResult> results = service().runForDate(LocalDate.of(2026, 12, 3));
    assertThat(results.get(0).matched()).isFalse();
    assertThat(txn.getStatus()).isEqualTo(BankTransaction.MatchStatus.EXCEPTION);

    // And the reverse: an OPEN invoice with no bank transaction stays OPEN.
    Invoice inv = openInvoice(2500, "USD", LocalDate.of(2026, 12, 3));
    when(transactions.findByStatus(BankTransaction.MatchStatus.PENDING)).thenReturn(List.of());
    when(invoices.findByStatus(InvoiceStatus.OPEN)).thenReturn(List.of(inv));
    assertThat(service().runForDate(LocalDate.of(2026, 12, 3))).isEmpty();
    assertThat(inv.getStatus()).isEqualTo(InvoiceStatus.OPEN);
  }
}
