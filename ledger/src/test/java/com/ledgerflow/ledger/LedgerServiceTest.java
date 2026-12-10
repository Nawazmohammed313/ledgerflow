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

/** Double-entry balance + hash chain, with the repository mocked. */
@ExtendWith(MockitoExtension.class)
class LedgerServiceTest {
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
  void balancedPostingIsAcceptedAndHashChained() {
    when(repository.findLatest()).thenReturn(Optional.empty());
    when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    LedgerEntry entry = service().post("inv_demo_001", balanced());
    assertThat(entry.totalDebits()).isEqualTo(entry.totalCredits()).isEqualTo(4999);
    assertThat(entry.getPreviousHash()).isEqualTo(HashChain.GENESIS_HASH);
    assertThat(entry.getEntryHash()).isNotBlank();
  }

  @Test
  void unbalancedPostingIsRejected() {
    List<LedgerLine> lines =
        List.of(
            new LedgerLine(LedgerAccount.ACCOUNTS_RECEIVABLE, 4999, 0),
            new LedgerLine(LedgerAccount.SUBSCRIPTION_REVENUE, 0, 4998));
    assertThatThrownBy(() -> service().post("inv_demo_001", lines))
        .isInstanceOf(UnbalancedPostingException.class);
  }

  @Test
  void hashChainDetectsTampering() {
    LedgerEntry genuine =
        new LedgerEntry(
            "inv_1",
            balanced(),
            HashChain.GENESIS_HASH,
            HashChain.hash(HashChain.GENESIS_HASH, "inv_1", balanced()));
    LedgerEntry tampered =
        new LedgerEntry("inv_1", balanced(), "forged-previous", genuine.getEntryHash());
    when(repository.findAll()).thenReturn(List.of(genuine, tampered));
    assertThat(service().verifyChain()).isFalse();
  }

  @Test
  void singleLinePostingIsRejected() {
    assertThatThrownBy(
            () -> service().post("inv_1", List.of(new LedgerLine(LedgerAccount.CASH, 100, 0))))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
