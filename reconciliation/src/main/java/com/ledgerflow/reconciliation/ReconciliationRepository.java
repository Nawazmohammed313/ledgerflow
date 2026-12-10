package com.ledgerflow.reconciliation;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReconciliationRepository extends JpaRepository<BankTransaction, String> {
  List<BankTransaction> findByStatus(BankTransaction.MatchStatus status);
}
