package com.ledgerflow.app.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import com.ledgerflow.app.outbox.OutboxRepository;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.Status;

/**
 * Outbox-lag health indicator (ADR-0014): UP when the relay is current, DOWN on an old unpublished
 * row or on too many unpublished rows. Written in a VM without Java/Maven — run {@code mvn test}
 * before claiming a green build.
 */
@ExtendWith(MockitoExtension.class)
class OutboxHealthIndicatorTest {

  @Mock OutboxRepository outbox;

  private OutboxHealthIndicator indicator() {
    return new OutboxHealthIndicator(outbox);
  }

  @Test
  void upWhenNothingUnpublished() {
    when(outbox.countUnpublished()).thenReturn(0L);
    when(outbox.oldestUnpublishedCreatedAt()).thenReturn(null);

    Health health = indicator().health();

    assertEquals(Status.UP, health.getStatus());
    assertEquals(0L, health.getDetails().get("unpublished"));
    assertEquals(0L, health.getDetails().get("oldestUnpublishedAgeSeconds"));
  }

  @Test
  void upWhenLagIsWithinThresholds() {
    when(outbox.countUnpublished()).thenReturn(50L);
    when(outbox.oldestUnpublishedCreatedAt()).thenReturn(Instant.now().minusSeconds(120));

    Health health = indicator().health();

    assertEquals(Status.UP, health.getStatus());
    assertEquals(50L, health.getDetails().get("unpublished"));
  }

  @Test
  void downWhenOldestRowIsOlderThanTenMinutes() {
    when(outbox.countUnpublished()).thenReturn(3L);
    when(outbox.oldestUnpublishedCreatedAt()).thenReturn(Instant.now().minusSeconds(601));

    Health health = indicator().health();

    assertEquals(Status.DOWN, health.getStatus());
    assertTrue(health.getDetails().containsKey("reason"));
  }

  @Test
  void downWhenTooManyRowsAreUnpublished() {
    when(outbox.countUnpublished()).thenReturn(1_001L);
    when(outbox.oldestUnpublishedCreatedAt()).thenReturn(Instant.now().minusSeconds(10));

    assertEquals(Status.DOWN, indicator().health().getStatus());
  }

  @Test
  void exactlyAtTheThresholdsIsStillUp() {
    when(outbox.countUnpublished()).thenReturn(1_000L);
    // 599s old: even if a second ticks between stubbing and the call,
    // the age is at most 600 — and the check is strict (>), so UP.
    when(outbox.oldestUnpublishedCreatedAt()).thenReturn(Instant.now().minusSeconds(599));

    assertEquals(Status.UP, indicator().health().getStatus());
  }
}
