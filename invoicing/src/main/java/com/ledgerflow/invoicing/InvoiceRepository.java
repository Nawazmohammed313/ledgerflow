package com.ledgerflow.invoicing;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InvoiceRepository extends JpaRepository<Invoice, String> {
  List<Invoice> findBySubscriptionId(String subscriptionId);

  List<Invoice> findByStatus(InvoiceStatus status);
}
