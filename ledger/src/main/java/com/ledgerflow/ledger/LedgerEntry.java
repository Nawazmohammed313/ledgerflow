package com.ledgerflow.ledger;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Append-only ledger entry. Immutable after insert: no setters, no UPDATE. Each entry is
 * hash-chained to the previous entry (see ADR 0002).
 */
@Entity
@Table(name = "ledger_entries")
public class LedgerEntry {
  @Id private String id = "le_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);

  @Column(nullable = false)
  private String reference; // e.g. invoice id — links the posting to its cause

  @ElementCollection(fetch = FetchType.EAGER)
  @CollectionTable(name = "ledger_entry_lines", joinColumns = @JoinColumn(name = "entry_id"))
  private List<LedgerLine> lines;

  @Column(name = "previous_hash", nullable = false)
  private String previousHash;

  @Column(name = "entry_hash", nullable = false, unique = true)
  private String entryHash;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();

  protected LedgerEntry() {}

  public LedgerEntry(
      String reference, List<LedgerLine> lines, String previousHash, String entryHash) {
    this.reference = reference;
    this.lines = List.copyOf(lines);
    this.previousHash = previousHash;
    this.entryHash = entryHash;
  }

  public String getId() {
    return id;
  }

  public String getReference() {
    return reference;
  }

  public List<LedgerLine> getLines() {
    return lines;
  }

  public String getPreviousHash() {
    return previousHash;
  }

  public String getEntryHash() {
    return entryHash;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public long totalDebits() {
    return lines.stream().mapToLong(LedgerLine::getDebitCents).sum();
  }

  public long totalCredits() {
    return lines.stream().mapToLong(LedgerLine::getCreditCents).sum();
  }
}
