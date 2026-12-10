package com.ledgerflow.app.web;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.tags.Tag;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI metadata. The live spec is served at {@code /v3/api-docs} and the UI at {@code
 * /swagger-ui.html} (both permitAll in SecurityConfig; they describe the surface, the endpoints
 * themselves still need a JWT). The hand-maintained contract in {@code docs/openapi.yaml} is the
 * reviewed copy — keep the two in agreement when endpoints change.
 *
 * <p>Auth model: a Bearer JWT whose {@code tenant_id} claim selects the tenant and whose {@code
 * roles} claim carries OWNER, ADMIN, MEMBER or READ_ONLY (see the {@code bearerAuth} scheme below
 * and the {@code @SecurityRequirement} annotations on the controllers). The demo issuer ({@code
 * POST /auth/demo/login}) mints such tokens locally; in production a real IdP does. The optional
 * {@code X-Tenant-Id} header must match the claim when both are sent; {@code Idempotency-Key} is
 * honoured on mutating {@code /api/v1/**} calls (ADR 0004).
 */
@Configuration
public class OpenApiConfig {

  @Bean
  OpenAPI ledgerflowOpenApi() {
    return new OpenAPI()
        .info(
            new Info()
                .title("LedgerFlow API")
                .version("0.1.0")
                .description(
                    "Event-driven subscription billing + payment reconciliation: "
                        + "subscriptions, invoices, double-entry ledger, metering, "
                        + "reconciliation, dashboard. Money is integer cents; "
                        + "idempotency is enforced at every boundary (see docs/).")
                .license(
                    new License()
                        .name(
                            "Proprietary — Copyright (c) 2026 Mohammed Nawaz. All Rights"
                                + " Reserved.")))
        .servers(List.of(new Server().url("http://localhost:8080").description("Local dev")))
        .tags(
            List.of(
                new Tag()
                    .name("Subscriptions")
                    .description("Subscription lifecycle (billing-core)"),
                new Tag().name("Invoices").description("Invoice issue / pay / void (invoicing)"),
                new Tag()
                    .name("Ledger")
                    .description("Double-entry postings, balances, hash chain (ledger)"),
                new Tag()
                    .name("Metering")
                    .description("Usage event ingestion and totals (metering)"),
                new Tag()
                    .name("Reconciliation")
                    .description("Bank-transaction matching (reconciliation)"),
                new Tag().name("Dashboard").description("Aggregates the Next.js UI reads"),
                new Tag()
                    .name("Auth (demo)")
                    .description("Demo issuer, sessions, invitations, MFA, audit")))
        .components(
            new Components()
                .addSecuritySchemes(
                    "bearerAuth",
                    new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description(
                            "Bearer JWT. Tenant comes from the token's tenant_id claim; roles come"
                                + " from its roles claim (OWNER, ADMIN, MEMBER, READ_ONLY). Mint"
                                + " one locally with POST /auth/demo/login (demo issuer only).")));
  }
}
