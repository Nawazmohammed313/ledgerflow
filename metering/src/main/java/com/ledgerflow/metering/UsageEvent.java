package com.ledgerflow.metering;

import jakarta.persistence.*;
import java.time.Instant;

/** One billable usage event. Deduplicated on eventId — replays are no-ops. */
@Entity
@Table(name = "usage_events", uniqueConstraints = @UniqueConstraint(columnNames = "event_id"))
public class UsageEvent {
  @Id
  @Column(name = "event_id", nullable = false)
  private String eventId;

  @Column(name = "subscription_id", nullable = false)
  private String subscriptionId;

  @Column(nullable = false)
  private String metric;

  @Column(nullable = false)
  private long quantity;

  @Column(name = "occurred_at", nullable = false)
  private Instant occurredAt = Instant.now();

  protected UsageEvent() {}

  public UsageEvent(String eventId, String subscriptionId, String metric, long quantity) {
    if (eventId == null || eventId.isBlank()) {
      throw new IllegalArgumentException("eventId must not be blank");
    }
    if (subscriptionId == null || subscriptionId.isBlank()) {
      throw new IllegalArgumentException("subscriptionId must not be blank");
    }
    if (metric == null || metric.isBlank()) {
      throw new IllegalArgumentException("metric must not be blank");
    }
    if (quantity < 0) {
      // Negative usage is not a refund: refunds/credits are ledger
      // operations. A negative quantity here would silently reduce
      // a billable total, so it is rejected at the edge instead.
      throw new IllegalArgumentException("quantity must be >= 0");
    }
    this.eventId = eventId;
    this.subscriptionId = subscriptionId;
    this.metric = metric;
    this.quantity = quantity;
  }

  public String getEventId() {
    return eventId;
  }

  public String getSubscriptionId() {
    return subscriptionId;
  }

  public String getMetric() {
    return metric;
  }

  public long getQuantity() {
    return quantity;
  }
}
