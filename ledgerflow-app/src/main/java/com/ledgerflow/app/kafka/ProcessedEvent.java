package com.ledgerflow.app.kafka;

import jakarta.persistence.*;
import java.time.Instant;

/** Deduplication record for idempotent consumers (eventId is the primary key). */
@Entity
@Table(name = "processed_events")
public class ProcessedEvent {
  @Id
  @Column(name = "event_id")
  private String eventId;

  @Column(name = "processed_at", nullable = false)
  private Instant processedAt = Instant.now();

  protected ProcessedEvent() {}

  public ProcessedEvent(String eventId) {
    this.eventId = eventId;
  }

  public String getEventId() {
    return eventId;
  }
}
