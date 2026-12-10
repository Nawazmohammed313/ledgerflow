package com.ledgerflow.app.outbox;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** Transactional outbox row (ADR 0003). Written in the same tx as the business row. */
@Entity
@Table(name = "outbox_events")
public class OutboxEvent {
  @Id private String id = UUID.randomUUID().toString();

  @Column(nullable = false)
  private String topic;

  @Column(name = "event_id", nullable = false, unique = true)
  private String eventId = UUID.randomUUID().toString();

  @Column(name = "aggregate_id", nullable = false)
  private String aggregateId;

  @Column(name = "event_type", nullable = false)
  private String eventType;

  @Column(nullable = false, columnDefinition = "TEXT")
  private String payload;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt = Instant.now();

  @Column(name = "published_at")
  private Instant publishedAt;

  @Column(nullable = false)
  private int attempts = 0;

  @Column(name = "last_error", columnDefinition = "TEXT")
  private String lastError;

  protected OutboxEvent() {}

  public OutboxEvent(String topic, String aggregateId, String eventType, String payload) {
    this.topic = topic;
    this.aggregateId = aggregateId;
    this.eventType = eventType;
    this.payload = payload;
  }

  public String getId() {
    return id;
  }

  public String getTopic() {
    return topic;
  }

  public String getEventId() {
    return eventId;
  }

  public String getAggregateId() {
    return aggregateId;
  }

  public String getEventType() {
    return eventType;
  }

  public String getPayload() {
    return payload;
  }

  public Instant getPublishedAt() {
    return publishedAt;
  }

  public int getAttempts() {
    return attempts;
  }

  public String getLastError() {
    return lastError;
  }

  public void markPublished() {
    this.publishedAt = Instant.now();
  }

  /** Records a failed publish attempt; the row stays unpublished and is retried. */
  public void recordFailedAttempt(String error) {
    this.attempts++;
    this.lastError = error == null ? null : error.substring(0, Math.min(error.length(), 2000));
  }
}
