package com.ledgerflow.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

/**
 * Cursor pagination on the subscription list (ADR-0014): limit capping, cursor decoding, malformed
 * cursor -> 400, limit+1 fetch. Written in a VM without Java/Maven — run {@code mvn test} before
 * claiming a green build.
 */
@ExtendWith(MockitoExtension.class)
class SubscriptionPaginationTest {

  private static final String TENANT = "tenant-1";

  @Mock SubscriptionRepository subscriptions;

  @Mock PlanRepository plans;

  @Mock PriceRepository prices;

  private SubscriptionService service() {
    return new SubscriptionService(subscriptions, plans, prices, new ProrationService());
  }

  private Subscription sub() {
    return new Subscription(
        "cust_demo_001", "PRO_MONTHLY", 1, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1));
  }

  @Test
  void limitIsCappedAtOneHundred() {
    when(subscriptions.findPageAfter(
            eq(TENANT), any(Instant.class), any(String.class), any(Pageable.class)))
        .thenReturn(List.of());

    service().listForTenant(TENANT, 500, null);

    ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
    verify(subscriptions)
        .findPageAfter(eq(TENANT), any(Instant.class), any(String.class), pageable.capture());
    assertThat(pageable.getValue().getPageSize()).isEqualTo(101); // limit 100 + 1
  }

  @Test
  void cursorPositionIsPassedToTheRepository() {
    Subscription first = sub();
    Subscription second = sub();
    when(subscriptions.findPageAfter(
            eq(TENANT), any(Instant.class), any(String.class), any(Pageable.class)))
        .thenReturn(List.of(first, second));

    String cursor = CursorPage.encode(first.getCreatedAt(), first.getId());
    CursorPage.Page<Subscription> page = service().listForTenant(TENANT, 50, cursor);

    assertThat(page.items()).containsExactly(first, second);
    assertThat(page.hasMore()).isFalse();
    ArgumentCaptor<Instant> ts = ArgumentCaptor.forClass(Instant.class);
    ArgumentCaptor<String> id = ArgumentCaptor.forClass(String.class);
    verify(subscriptions)
        .findPageAfter(eq(TENANT), ts.capture(), id.capture(), any(Pageable.class));
    assertThat(ts.getValue()).isEqualTo(first.getCreatedAt());
    assertThat(id.getValue()).isEqualTo(first.getId());
  }

  @Test
  void nextCursorPointsAtTheLastReturnedRow() {
    Subscription first = sub();
    Subscription second = sub();
    Subscription third = sub();
    when(subscriptions.findPageAfter(
            eq(TENANT), any(Instant.class), any(String.class), any(Pageable.class)))
        .thenReturn(List.of(first, second, third));

    CursorPage.Page<Subscription> page = service().listForTenant(TENANT, 2, null);

    assertThat(page.items()).containsExactly(first, second);
    assertThat(page.hasMore()).isTrue();
    assertThat(CursorPage.decode(page.nextCursor()))
        .hasValue(new CursorPage.Cursor(second.getCreatedAt(), second.getId()));
  }

  @Test
  void malformedCursorThrowsIllegalArgument() {
    assertThatThrownBy(() -> service().listForTenant(TENANT, 50, "not-a-cursor"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("invalid cursor");
  }

  @Test
  void blankCursorStartsAtTheBeginning() {
    when(subscriptions.findPageAfter(
            eq(TENANT), any(Instant.class), any(String.class), any(Pageable.class)))
        .thenReturn(List.of(sub()));

    CursorPage.Page<Subscription> page = service().listForTenant(TENANT, 50, "  ");

    assertThat(page.items()).hasSize(1);
    ArgumentCaptor<Instant> ts = ArgumentCaptor.forClass(Instant.class);
    verify(subscriptions)
        .findPageAfter(eq(TENANT), ts.capture(), any(String.class), any(Pageable.class));
    assertThat(ts.getValue()).isEqualTo(Instant.EPOCH);
  }
}
