package com.ledgerflow.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.ledgerflow.invoicing.Invoice;
import com.ledgerflow.invoicing.InvoiceRepository;
import com.ledgerflow.invoicing.InvoiceStatus;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ReconciliationServiceTest {
  @Mock ReconciliationRepository transactions;
  @Mock InvoiceRepository invoices;

  private ReconciliationService service() {
    return new ReconciliationService(transactions, invoices);
  }

  private Invoice openInvoice(String id, long cents, LocalDate due) {
    Invoice inv = new Invoice("sub_demo_001", cents, "USD", due);
    // Invoice id is generated; match() uses the reference, so use reflection-free
    // approach: the service matches on inv.getId() == txn reference for exact.
    // For the heuristic test the id does not matter.
    return inv;
  }

  @Test
  void exactMatchWins() {
    Invoice inv = openInvoice("inv_demo_001", 9998, LocalDate.of(2026, 12, 15));
    BankTransaction txn =
        new BankTransaction(
            "txn_1", inv.getId(), 9998, "USD", LocalDate.of(2026, 12, 2), "Demo Acme Corp");
    MatchResult result = service().match(txn, List.of(inv));
    assertThat(result.matched()).isTrue();
    assertThat(result.rule()).isEqualTo(MatchResult.MatchRule.EXACT);
    assertThat(result.score()).isEqualTo(1.0);
  }

  @Test
  void heuristicMatchWithinToleranceAndDateWindow() {
    Invoice inv = openInvoice("inv_x", 5000, LocalDate.of(2026, 12, 2));
    BankTransaction txn =
        new BankTransaction(
            "txn_2", "TRUNCATED-REF", 5000, "USD", LocalDate.of(2026, 12, 2), "Demo Acme Corp");
    MatchResult result = service().match(txn, List.of(inv));
    assertThat(result.matched()).isTrue();
    assertThat(result.rule()).isEqualTo(MatchResult.MatchRule.HEURISTIC);
  }

  @Test
  void farDateGoesToException() {
    Invoice inv = openInvoice("inv_x", 5000, LocalDate.of(2026, 12, 2));
    BankTransaction txn =
        new BankTransaction(
            "txn_3", "NO-REF", 5000, "USD", LocalDate.of(2026, 12, 20), "Demo Acme Corp");
    MatchResult result = service().match(txn, List.of(inv));
    assertThat(result.matched()).isFalse();
  }

  @Test
  void runMarksUnmatchedAsException() {
    BankTransaction txn =
        new BankTransaction("txn_4", "UNKNOWN", 2500, "USD", LocalDate.of(2026, 12, 3), "Unknown");
    when(transactions.findByStatus(BankTransaction.MatchStatus.PENDING)).thenReturn(List.of(txn));
    when(invoices.findByStatus(InvoiceStatus.OPEN)).thenReturn(List.of());
    List<MatchResult> results = service().runForDate(LocalDate.of(2026, 12, 3));
    assertThat(results).hasSize(1);
    assertThat(results.get(0).matched()).isFalse();
    assertThat(txn.getStatus()).isEqualTo(BankTransaction.MatchStatus.EXCEPTION);
  }
}
