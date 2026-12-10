package com.ledgerflow.ledger;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LedgerRepository extends JpaRepository<LedgerEntry, String> {
  @Query("select e from LedgerEntry e order by e.createdAt desc limit 1")
  Optional<LedgerEntry> findLatest();

  @Query(
      "select coalesce(sum(l.debitCents - l.creditCents), 0) from LedgerEntry e join e.lines l"
          + " where l.account = :account")
  long balanceCents(@Param("account") LedgerAccount account);
}
