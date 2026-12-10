package com.ledgerflow.ledger;

import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Double-entry posting + hash-chained audit trail. Validation happens BEFORE any row is written, so
 * a bad posting is atomic: nothing lands.
 */
@Service
public class LedgerService {
  private final LedgerRepository repository;

  public LedgerService(LedgerRepository repository) {
    this.repository = repository;
  }

  @Transactional
  public LedgerEntry post(String reference, List<LedgerLine> lines) {
    if (reference == null || reference.isBlank()) {
      throw new IllegalArgumentException("a posting needs a non-blank reference");
    }
    if (lines == null || lines.size() < 2) {
      throw new IllegalArgumentException("a posting needs at least two lines");
    }
    long debits = lines.stream().mapToLong(LedgerLine::getDebitCents).sum();
    long credits = lines.stream().mapToLong(LedgerLine::getCreditCents).sum();
    if (debits != credits) throw new UnbalancedPostingException(debits, credits);

    String previousHash =
        repository.findLatest().map(LedgerEntry::getEntryHash).orElse(HashChain.GENESIS_HASH);
    String entryHash = HashChain.hash(previousHash, reference, lines);
    return repository.save(new LedgerEntry(reference, lines, previousHash, entryHash));
  }

  /** Recompute the whole chain; returns false at the first tampered entry. O(n) — run as a job. */
  @Transactional(readOnly = true)
  public boolean verifyChain() {
    List<LedgerEntry> entries = repository.findAll();
    String expectedPrevious = HashChain.GENESIS_HASH;
    for (LedgerEntry entry : entries) {
      if (!entry.getPreviousHash().equals(expectedPrevious)) return false;
      String recomputed =
          HashChain.hash(entry.getPreviousHash(), entry.getReference(), entry.getLines());
      if (!recomputed.equals(entry.getEntryHash())) return false;
      expectedPrevious = entry.getEntryHash();
    }
    return true;
  }

  /**
   * Post a reversal of an earlier posting (refund / credit). Every leg is swapped debit &lt;-&gt;
   * credit, so the reversal nets the original to zero while leaving both postings in the audit
   * trail — a refund never deletes or edits the original entry. The reference is the original
   * reference suffixed {@code :reversal}, so the pair is findable and a second reversal of the same
   * posting is visible (two reversals would double-refund; callers must check for an existing
   * {@code :reversal} posting before refunding again).
   */
  @Transactional
  public LedgerEntry postReversal(String originalReference, List<LedgerLine> originalLines) {
    if (originalReference == null || originalReference.isBlank()) {
      throw new IllegalArgumentException("a reversal needs the original reference");
    }
    return post(originalReference + ":reversal", reversalLines(originalLines));
  }

  /** Swap every leg's debit/credit. Pure function, unit-testable. */
  public static List<LedgerLine> reversalLines(List<LedgerLine> lines) {
    if (lines == null || lines.isEmpty()) {
      throw new IllegalArgumentException("a reversal needs the original lines");
    }
    return lines.stream()
        .map(l -> new LedgerLine(l.getAccount(), l.getCreditCents(), l.getDebitCents()))
        .toList();
  }

  public long balanceCents(LedgerAccount account) {
    return repository.balanceCents(account);
  }
}
