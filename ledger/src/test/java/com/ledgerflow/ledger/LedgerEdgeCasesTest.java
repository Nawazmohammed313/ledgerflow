package com.ledgerflow.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Ledger edges: reversals (refunds), blank references, empty-chain verification. */
@ExtendWith(MockitoExtension.class)
class LedgerEdgeCasesTest {
  @Mock LedgerRepository repository;

  private LedgerService service() {
    return new LedgerService(repository);
  }

  private List<LedgerLine> balanced() {
    return List.of(
        new LedgerLine(LedgerAccount.ACCOUNTS_RECEIVABLE, 4999, 0),
        new LedgerLine(LedgerAccount.SUBSCRIPTION_REVENUE, 0, 4999));
  }

  @Test
  void reversalSwapsEveryLeg() {
    List<LedgerLine> reversed = LedgerService.reversalLines(balanced());
    assertThat(reversed.get(0).getDebitCents()).isZero();
    assertThat(reversed.get(0).getCreditCents()).isEqualTo(4999);
    assertThat(reversed.get(1).getDebitCents()).isEqualTo(4999);
    assertThat(reversed.get(1).getCreditCents()).isZero();
  }

  @Test
  void postReversalCreatesBalancedReversalEntry() {
    when(repository.findLatest()).thenReturn(Optional.empty());
    when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    LedgerEntry reversal = service().postReversal("inv_demo_001", balanced());
    assertThat(reversal.getReference()).isEqualTo("inv_demo_001:reversal");
    assertThat(reversal.totalDebits()).isEqualTo(reversal.totalCredits()).isEqualTo(4999);
    assertThat(reversal.getLines().get(0).getAccount())
        .isEqualTo(LedgerAccount.ACCOUNTS_RECEIVABLE);
  }

  @Test
  void reversalOfEmptyLinesIsRejected() {
    assertThatThrownBy(() -> LedgerService.reversalLines(List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void postRejectsBlankOrNullReference() {
    assertThatThrownBy(() -> service().post("  ", balanced()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service().post(null, balanced()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void zeroLineIsRejectedByLedgerLine() {
    assertThatThrownBy(() -> new LedgerLine(LedgerAccount.CASH, 0, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void verifyChainOnEmptyLedgerIsTrue() {
    when(repository.findAll()).thenReturn(List.of());
    assertThat(service().verifyChain()).isTrue();
  }

  @Test
  void multiLegPostingMustStillBalance() {
    // Three legs: a split credit (revenue + tax) against one debit.
    List<LedgerLine> split =
        List.of(
            new LedgerLine(LedgerAccount.ACCOUNTS_RECEIVABLE, 1100, 0),
            new LedgerLine(LedgerAccount.SUBSCRIPTION_REVENUE, 0, 1000),
            new LedgerLine(LedgerAccount.TAX_PAYABLE, 0, 100));
    when(repository.findLatest()).thenReturn(Optional.empty());
    when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    LedgerEntry entry = service().post("inv_tax_001", split);
    assertThat(entry.totalDebits()).isEqualTo(entry.totalCredits()).isEqualTo(1100);
  }

  @Test
  void negativeBalanceIsAValidCreditHeavyBalance() {
    // Revenue is credit-heavy: balance (debits - credits) is negative
    // for a healthy revenue account. A negative balance is data, not
    // an error, and must be returned as-is.
    when(repository.balanceCents(LedgerAccount.SUBSCRIPTION_REVENUE)).thenReturn(-4999L);
    assertThat(service().balanceCents(LedgerAccount.SUBSCRIPTION_REVENUE)).isEqualTo(-4999L);
  }
}
