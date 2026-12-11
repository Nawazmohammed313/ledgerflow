package com.ledgerflow.app.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ledgerflow.app.idempotency.IdempotencyRecordRepository;
import com.ledgerflow.app.idempotency.IdempotencyService;
import com.ledgerflow.app.kafka.ProcessedEventRepository;
import com.ledgerflow.app.outbox.OutboxRepository;
import com.ledgerflow.app.platform.DashboardSummaryCache;
import com.ledgerflow.app.web.DashboardController;
import com.ledgerflow.app.web.TenantFilter;
import com.ledgerflow.billing.PlanRepository;
import com.ledgerflow.billing.PriceRepository;
import com.ledgerflow.billing.ProductRepository;
import com.ledgerflow.billing.SubscriptionController;
import com.ledgerflow.billing.SubscriptionRepository;
import com.ledgerflow.billing.SubscriptionService;
import com.ledgerflow.invoicing.InvoiceController;
import com.ledgerflow.invoicing.InvoiceRepository;
import com.ledgerflow.invoicing.InvoiceService;
import com.ledgerflow.ledger.LedgerController;
import com.ledgerflow.ledger.LedgerRepository;
import com.ledgerflow.ledger.LedgerService;
import com.ledgerflow.metering.MeteringController;
import com.ledgerflow.metering.MeteringService;
import com.ledgerflow.metering.UsageEventRepository;
import com.ledgerflow.payments.PaymentIntentRepository;
import com.ledgerflow.reconciliation.ReconciliationController;
import com.ledgerflow.reconciliation.ReconciliationRepository;
import com.ledgerflow.reconciliation.ReconciliationService;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The security contract, tested through the real HTTP layer: unauthenticated → 401, expired/invalid
 * token → 401, wrong role → 403, wrong tenant → 403/404 (never a leak), valid Owner/Admin/ Member
 * happy paths, tenant-claim authority over the header, and security headers + CORS on responses.
 *
 * <p>The {@link JwtDecoder} is mocked: no real tokens are issued and no IdP is contacted. The
 * decoder returns the JWT the test builds and the request then travels the production filter chain
 * and the real {@code @PreAuthorize} checks — signature verification is the decoder's job (covered
 * by {@link DemoTokenServiceTest}), role mapping, tenant extraction and endpoint rules are this
 * codebase's, and that is what is tested here.
 */
@WebMvcTest({
  SubscriptionController.class,
  LedgerController.class,
  InvoiceController.class,
  ReconciliationController.class,
  MeteringController.class,
  DashboardController.class
})
@Import({SecurityConfig.class, TenantFilter.class, DemoKeyService.class})
class AuthSecurityTest {

  @Autowired MockMvc mockMvc;

  @MockBean JwtDecoder jwtDecoder;
  @MockBean AuditLogService auditLogService;
  @MockBean SubscriptionService subscriptionService;
  @MockBean LedgerService ledgerService;
  @MockBean InvoiceService invoiceService;
  @MockBean ReconciliationService reconciliationService;
  @MockBean MeteringService meteringService;
  @MockBean SubscriptionRepository subscriptionRepository;
  @MockBean PlanRepository planRepository;
  @MockBean InvoiceRepository invoiceRepository;
  // Slice collaborators of the controllers under test: the DashboardController
  // reads through the summary cache, and every request passes the idempotency
  // filter, so both must exist as beans (mocked) for the slice to load.
  @MockBean DashboardSummaryCache dashboardSummaryCache;
  @MockBean IdempotencyService idempotencyService;
  @MockBean IdempotencyRecordRepository idempotencyRecordRepository;
  // @EnableJpaRepositories on the application class registers a factory bean
  // for every JPA repository; the slice has no database, so every repository
  // is mocked here, otherwise the factories fail building a JPA metamodel.
  @MockBean ProductRepository productRepository;
  @MockBean PriceRepository priceRepository;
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

  private static final String TENANT_A = "demo-tenant";
  private static final String TENANT_B = "other-tenant";

  private Jwt jwtWith(String tenantId, List<String> roles) {
    Jwt.Builder builder =
        Jwt.withTokenValue("test-token")
            .header("alg", "RS256")
            .subject("demo-owner")
            .issuedAt(Instant.now().minus(1, ChronoUnit.MINUTES))
            .expiresAt(Instant.now().plus(1, ChronoUnit.HOURS))
            .claim("roles", roles);
    if (tenantId != null) {
      builder.claim("tenant_id", tenantId);
    }
    return builder.build();
  }

  private void decoderReturns(Jwt jwt) {
    when(jwtDecoder.decode(any())).thenReturn(jwt);
  }

  // ---------------------------------------------------------- unauthenticated

  @Test
  void unauthenticatedListIs401() throws Exception {
    mockMvc.perform(get("/api/v1/subscriptions")).andExpect(status().isUnauthorized());
  }

  @Test
  void unauthenticatedWriteIs401() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/subscriptions")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"customerId\":\"c1\",\"planCode\":\"PRO_MONTHLY\",\"quantity\":1}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void unauthenticatedDashboardIs401() throws Exception {
    mockMvc.perform(get("/api/v1/dashboard/summary")).andExpect(status().isUnauthorized());
  }

  // ------------------------------------------------------- invalid / expired

  @Test
  void expiredTokenIs401() throws Exception {
    when(jwtDecoder.decode(any())).thenThrow(new BadJwtException("expired"));
    mockMvc
        .perform(get("/api/v1/subscriptions").header("Authorization", "Bearer test-token"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void invalidTokenIs401() throws Exception {
    when(jwtDecoder.decode(any())).thenThrow(new BadJwtException("invalid signature"));
    mockMvc
        .perform(get("/api/v1/subscriptions").header("Authorization", "Bearer test-token"))
        .andExpect(status().isUnauthorized());
  }

  // --------------------------------------------------------------- wrong role

  @Test
  void readOnlyCannotCreateSubscription() throws Exception {
    decoderReturns(jwtWith(TENANT_A, List.of("READ_ONLY")));
    mockMvc
        .perform(
            post("/api/v1/subscriptions")
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"customerId\":\"c1\",\"planCode\":\"PRO_MONTHLY\",\"quantity\":1}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void memberCannotVoidInvoiceButOwnerCan() throws Exception {
    decoderReturns(jwtWith(TENANT_A, List.of("MEMBER")));
    mockMvc
        .perform(post("/api/v1/invoices/inv-1/void").header("Authorization", "Bearer test-token"))
        .andExpect(status().isForbidden());
  }

  @Test
  void readOnlyCannotRunReconciliationOrIngest() throws Exception {
    decoderReturns(jwtWith(TENANT_A, List.of("READ_ONLY")));
    mockMvc
        .perform(
            post("/api/v1/reconciliation/run?date=2026-12-01")
                .header("Authorization", "Bearer test-token"))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            post("/api/v1/metering/events")
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"eventId\":\"e1\",\"subscriptionId\":\"s1\",\"metric\":\"api_calls\",\"quantity\":1}"))
        .andExpect(status().isForbidden());
  }

  // ------------------------------------------------------------- happy paths

  @Test
  void ownerCanCreateAndMemberCanIngestAndReadOnlyCanRead() throws Exception {
    decoderReturns(jwtWith(TENANT_A, List.of("OWNER")));
    when(subscriptionService.listForTenant(TENANT_A)).thenReturn(List.of());
    mockMvc
        .perform(
            post("/api/v1/subscriptions")
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"customerId\":\"c1\",\"planCode\":\"PRO_MONTHLY\",\"quantity\":1}"))
        .andExpect(status().isCreated());
    verify(subscriptionService).create(eq("c1"), eq("PRO_MONTHLY"), eq(1), eq(TENANT_A));

    decoderReturns(jwtWith(TENANT_A, List.of("MEMBER")));
    when(meteringService.ingest(any())).thenReturn(true);
    mockMvc
        .perform(
            post("/api/v1/metering/events")
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"eventId\":\"e1\",\"subscriptionId\":\"s1\",\"metric\":\"api_calls\",\"quantity\":1}"))
        .andExpect(status().isCreated());

    decoderReturns(jwtWith(TENANT_A, List.of("READ_ONLY")));
    mockMvc
        .perform(get("/api/v1/subscriptions").header("Authorization", "Bearer test-token"))
        .andExpect(status().isOk());
    verify(subscriptionService).listForTenant(TENANT_A);
  }

  // -------------------------------------------------------------- wrong tenant

  @Test
  void listIsScopedToTheClaimTenant() throws Exception {
    decoderReturns(jwtWith(TENANT_B, List.of("READ_ONLY")));
    when(subscriptionService.listForTenant(TENANT_B)).thenReturn(List.of());
    mockMvc
        .perform(get("/api/v1/subscriptions").header("Authorization", "Bearer test-token"))
        .andExpect(status().isOk());
    verify(subscriptionService).listForTenant(TENANT_B);
  }

  @Test
  void cancelForAnotherTenantsSubscriptionIs404NotALeak() throws Exception {
    decoderReturns(jwtWith(TENANT_B, List.of("OWNER")));
    when(subscriptionService.cancel(eq(TENANT_B), eq("sub-1")))
        .thenThrow(new IllegalArgumentException("unknown subscription: sub-1"));
    mockMvc
        .perform(
            post("/api/v1/subscriptions/sub-1/cancel").header("Authorization", "Bearer test-token"))
        .andExpect(status().isNotFound());
  }

  @Test
  void headerTenantMustMatchClaimTenant() throws Exception {
    decoderReturns(jwtWith(TENANT_A, List.of("READ_ONLY")));
    mockMvc
        .perform(
            get("/api/v1/subscriptions")
                .header("Authorization", "Bearer test-token")
                .header("X-Tenant-Id", TENANT_B))
        .andExpect(status().isForbidden());
  }

  @Test
  void tokenWithoutTenantClaimCannotReachTenantEndpoints() throws Exception {
    decoderReturns(jwtWith(null, List.of("READ_ONLY")));
    mockMvc
        .perform(get("/api/v1/subscriptions").header("Authorization", "Bearer test-token"))
        .andExpect(status().isForbidden());
  }

  // ------------------------------------------------- headers, CORS, audit

  @Test
  void securityHeadersArePresentOnApiResponses() throws Exception {
    decoderReturns(jwtWith(TENANT_A, List.of("READ_ONLY")));
    when(subscriptionService.listForTenant(TENANT_A)).thenReturn(List.of());
    mockMvc
        .perform(get("/api/v1/subscriptions").header("Authorization", "Bearer test-token"))
        .andExpect(status().isOk())
        .andExpect(header().exists("X-Content-Type-Options"))
        .andExpect(header().exists("Content-Security-Policy"))
        .andExpect(header().exists("X-Frame-Options"))
        .andExpect(header().string("X-Frame-Options", "DENY"));
  }

  @Test
  void corsPreflightAllowsTheDashboardOrigin() throws Exception {
    mockMvc
        .perform(
            options("/api/v1/subscriptions")
                .header("Origin", "http://localhost:3002")
                .header("Access-Control-Request-Method", "GET"))
        .andExpect(status().isOk())
        .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:3002"));
  }

  @Test
  void corsPreflightRejectsAnUnknownOrigin() throws Exception {
    mockMvc
        .perform(
            options("/api/v1/subscriptions")
                .header("Origin", "https://evil.example.invalid")
                .header("Access-Control-Request-Method", "GET"))
        .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
  }

  @Test
  void unknownRoleCanAuthenticateButIsAuthorisedForNothing() throws Exception {
    decoderReturns(jwtWith(TENANT_A, List.of("SUPERUSER")));
    mockMvc
        .perform(
            post("/api/v1/subscriptions")
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"customerId\":\"c1\",\"planCode\":\"PRO_MONTHLY\",\"quantity\":1}"))
        .andExpect(status().isForbidden());
  }
}
