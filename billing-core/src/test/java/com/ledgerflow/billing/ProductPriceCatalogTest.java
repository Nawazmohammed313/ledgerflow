package com.ledgerflow.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Product → Price → Subscription (ADR 0016): create resolves the plan's default price. */
@ExtendWith(MockitoExtension.class)
class ProductPriceCatalogTest {
  @Mock SubscriptionRepository subscriptions;
  @Mock PlanRepository plans;
  @Mock PriceRepository prices;

  private SubscriptionService service() {
    return new SubscriptionService(subscriptions, plans, prices, new ProrationService());
  }

  @Test
  void productAndPriceValidateTheirInvariants() {
    assertThatThrownBy(() -> new Product("", null)).isInstanceOf(IllegalArgumentException.class);
    Product product = new Product("Pro", "Pro plan");
    assertThat(product.getId()).startsWith("prod_");
    assertThatThrownBy(() -> new Price(product.getId(), -1, "USD", Price.Interval.MONTHLY))
        .isInstanceOf(IllegalArgumentException.class);
    Price price = new Price(product.getId(), 4999, "USD", Price.Interval.MONTHLY);
    assertThat(price.getId()).startsWith("price_");
    assertThat(price.amount()).isEqualTo(Money.ofCents(4999, "USD"));
  }

  @Test
  void createResolvesDefaultPrice() {
    Plan plan = new Plan("PRO_MONTHLY", "Pro", 4999, "USD", Plan.BillingPeriod.MONTHLY);
    plan.setDefaultPriceId("price_pro_monthly");
    Price price = new Price("prod_pro", 4999, "USD", Price.Interval.MONTHLY);
    when(plans.findById("PRO_MONTHLY")).thenReturn(Optional.of(plan));
    when(prices.findById("price_pro_monthly")).thenReturn(Optional.of(price));
    when(subscriptions.save(any())).thenAnswer(inv -> inv.getArgument(0));
    Subscription sub = service().create("cust_demo_001", "PRO_MONTHLY", 1, "tenant-1");
    assertThat(sub.getPriceId()).isEqualTo(price.getId());
    assertThat(sub.getStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
  }

  @Test
  void createWithoutDefaultPriceLeavesPriceUnset() {
    Plan plan = new Plan("PRO_MONTHLY", "Pro", 4999, "USD", Plan.BillingPeriod.MONTHLY);
    when(plans.findById("PRO_MONTHLY")).thenReturn(Optional.of(plan));
    when(subscriptions.save(any())).thenAnswer(inv -> inv.getArgument(0));
    Subscription sub = service().create("cust_demo_001", "PRO_MONTHLY", 1, "tenant-1");
    assertThat(sub.getPriceId()).isNull();
  }
}
