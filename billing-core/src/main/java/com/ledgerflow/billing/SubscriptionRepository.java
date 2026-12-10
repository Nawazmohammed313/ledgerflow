package com.ledgerflow.billing;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SubscriptionRepository extends JpaRepository<Subscription, String> {
  List<Subscription> findByCustomerId(String customerId);

  List<Subscription> findByTenantId(String tenantId);

  /** Bounded tenant list — the list endpoint caps the page size (see controller). */
  List<Subscription> findByTenantId(String tenantId, Pageable pageable);

  /**
   * Keyset page: rows after {@code (after, afterId)} in {@code (created_at, id)} order. Served from
   * the (tenant_id, created_at) index family — no offset scan.
   */
  @Query(
      value =
          "select * from subscriptions where tenant_id = :tenantId"
              + " and (created_at, id) > (:after, :afterId)"
              + " order by created_at asc, id asc",
      nativeQuery = true)
  List<Subscription> findPageAfter(
      @Param("tenantId") String tenantId,
      @Param("after") Instant after,
      @Param("afterId") String afterId,
      Pageable pageable);

  List<Subscription> findByStatus(SubscriptionStatus status);

  List<Subscription> findByTenantIdAndStatus(String tenantId, SubscriptionStatus status);

  /**
   * Tenant-scoped lookup by id. Every mutation must use this, never {@code findById}: an id alone
   * proves nothing about who may touch the row. A wrong-tenant lookup returns empty —
   * indistinguishable from "not found", so existence in another tenant is not leaked.
   */
  Optional<Subscription> findByIdAndTenantId(String id, String tenantId);
}
