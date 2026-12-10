package com.ledgerflow.metering;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Ingest + aggregate usage. Ingestion is idempotent on eventId. */
@Service
public class MeteringService {
  private final UsageEventRepository repository;

  public MeteringService(UsageEventRepository repository) {
    this.repository = repository;
  }

  /**
   * @return true if the event was new, false if it was a duplicate replay.
   */
  @Transactional
  public boolean ingest(UsageEvent event) {
    if (repository.existsById(event.getEventId())) return false;
    repository.save(event);
    return true;
  }

  public long totalQuantity(String subscriptionId, String metric) {
    return repository.totalQuantity(subscriptionId, metric);
  }

  /** Price usage at a per-unit rate in cents. */
  public long priceCents(String subscriptionId, String metric, long unitPriceCents) {
    return Math.multiplyExact(totalQuantity(subscriptionId, metric), unitPriceCents);
  }
}
