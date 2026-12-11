package com.ledgerflow.billing;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PriceRepository extends JpaRepository<Price, String> {
  List<Price> findByProductId(String productId);
}
