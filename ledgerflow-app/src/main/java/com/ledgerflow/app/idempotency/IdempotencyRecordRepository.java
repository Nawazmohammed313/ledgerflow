package com.ledgerflow.app.idempotency;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, Long> {
  Optional<IdempotencyRecord> findByScopeAndKey(String scope, String key);

  Optional<IdempotencyRecord> findByScopeAndShardKeyAndKey(String scope, int shardKey, String key);

  void deleteByScopeAndShardKeyAndKey(String scope, int shardKey, String key);
}
