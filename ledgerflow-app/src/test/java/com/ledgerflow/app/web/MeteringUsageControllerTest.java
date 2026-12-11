package com.ledgerflow.app.web;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ledgerflow.app.idempotency.IdempotencyRecordRepository;
import com.ledgerflow.app.idempotency.IdempotencyService;
import com.ledgerflow.app.kafka.ProcessedEventRepository;
import com.ledgerflow.app.outbox.OutboxRepository;
import com.ledgerflow.app.resilience.MeteringServiceClient;
import com.ledgerflow.app.resilience.MeteringUnavailableException;
import com.ledgerflow.billing.PlanRepository;
import com.ledgerflow.billing.PriceRepository;
import com.ledgerflow.billing.ProductRepository;
import com.ledgerflow.billing.SubscriptionRepository;
import com.ledgerflow.invoicing.InvoiceRepository;
import com.ledgerflow.ledger.LedgerRepository;
import com.ledgerflow.metering.UsageEventRepository;
import com.ledgerflow.payments.PaymentIntentRepository;
import com.ledgerflow.reconciliation.ReconciliationRepository;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Usage-query proxy endpoint: 200 with the total when metering answers, 503 (not 500) when it does
 * not. Written in a VM without Java/Maven — run {@code mvn test} before claiming a green build.
 *
 * <p>{@code @WithMockUser} supplies the authenticated caller the endpoint requires
 * ({@code @PreAuthorize("isAuthenticated()")}, ADR 0013): this test pins the controller's mapping
 * and the 503 behaviour, not the security chain (covered by AuthSecurityTest).
 */
@WebMvcTest(MeteringUsageController.class)
@WithMockUser
class MeteringUsageControllerTest {

  @Autowired MockMvc mockMvc;

  @MockBean MeteringServiceClient metering;

  // The idempotency filter runs on every request in the slice, so its
  // service must exist as a bean (mocked) for the context to load.
  @MockBean IdempotencyService idempotencyService;
  @MockBean IdempotencyRecordRepository idempotencyRecordRepository;

  // @EnableJpaRepositories on the application class registers a factory bean
  // for every JPA repository; the slice has no database, so every repository
  // is mocked here, otherwise the factories fail building a JPA metamodel.
  @MockBean SubscriptionRepository subscriptionRepository;
  @MockBean PlanRepository planRepository;
  @MockBean ProductRepository productRepository;
  @MockBean PriceRepository priceRepository;
  @MockBean InvoiceRepository invoiceRepository;
  @MockBean LedgerRepository ledgerRepository;
  @MockBean ReconciliationRepository reconciliationRepository;
  @MockBean UsageEventRepository usageEventRepository;
  @MockBean OutboxRepository outboxRepository;
  @MockBean ProcessedEventRepository processedEventRepository;
  @MockBean PaymentIntentRepository paymentIntentRepository;

  // The same scan registers the shared EntityManager bean, which needs an
  // EntityManagerFactory in the context. A @MockBean does not satisfy this
  // reference, so it is a plain @Bean returning a mock.
  @TestConfiguration
  static class EntityManagerFactoryConfig {
    @Bean
    EntityManagerFactory entityManagerFactory() {
      return mock(EntityManagerFactory.class);
    }
  }

  @Test
  void totalReturnsMeteringTotal() throws Exception {
    when(metering.totalUsage("sub_1", "api_calls")).thenReturn(1500L);
    mockMvc
        .perform(get("/api/v1/metering-usage/sub_1").param("metric", "api_calls"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.subscriptionId").value("sub_1"))
        .andExpect(jsonPath("$.metric").value("api_calls"))
        .andExpect(jsonPath("$.totalQuantity").value(1500));
  }

  @Test
  void meteringDownIsServiceUnavailable() throws Exception {
    when(metering.totalUsage("sub_1", "api_calls"))
        .thenThrow(new MeteringUnavailableException("metering service unavailable"));
    mockMvc
        .perform(get("/api/v1/metering-usage/sub_1").param("metric", "api_calls"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error").exists());
  }
}
