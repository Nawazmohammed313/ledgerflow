package com.ledgerflow.app.outbox;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OutboxRepository extends JpaRepository<OutboxEvent, String> {
  @Query(
      value =
          "select * from outbox_events where published_at is null order by created_at limit 100 for"
              + " update skip locked",
      nativeQuery = true)
  List<OutboxEvent> findUnpublishedBatch();

  /** Rows still waiting for the relay — the outbox-lag gauge and health indicator. */
  @Query("select count(o) from OutboxEvent o where o.publishedAt is null")
  long countUnpublished();

  /** Creation time of the oldest unpublished row (null when the outbox is drained). */
  @Query("select min(o.createdAt) from OutboxEvent o where o.publishedAt is null")
  java.time.Instant oldestUnpublishedCreatedAt();
}
