package com.ledgerflow.payments;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentIntentRepository extends JpaRepository<PaymentIntent, String> {
  List<PaymentIntent> findByInvoiceId(String invoiceId);

  Optional<PaymentIntent> findByProviderReference(String providerReference);

  Optional<PaymentIntent> findByIdempotencyKey(String idempotencyKey);
}
