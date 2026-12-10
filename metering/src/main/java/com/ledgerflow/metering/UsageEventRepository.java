package com.ledgerflow.metering;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UsageEventRepository extends JpaRepository<UsageEvent, String> {
  @Query(
      "select coalesce(sum(e.quantity), 0) from UsageEvent e where e.subscriptionId ="
          + " :subscriptionId and e.metric = :metric")
  long totalQuantity(
      @Param("subscriptionId") String subscriptionId, @Param("metric") String metric);
}
