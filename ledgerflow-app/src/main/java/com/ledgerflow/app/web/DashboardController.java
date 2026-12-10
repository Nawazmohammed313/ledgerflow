package com.ledgerflow.app.web;

import com.ledgerflow.app.platform.DashboardSummaryCache;
import com.ledgerflow.billing.PlanRepository;
import com.ledgerflow.billing.Subscription;
import com.ledgerflow.billing.SubscriptionRepository;
import com.ledgerflow.billing.SubscriptionStatus;
import com.ledgerflow.invoicing.InvoiceRepository;
import com.ledgerflow.reconciliation.ReconciliationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Aggregates the dashboard reads the Next.js UI from (MRR, match rate, counts). */
@RestController
@RequestMapping("/api/v1/dashboard")
@Tag(name = "Dashboard")
@SecurityRequirement(name = "bearerAuth")
public class DashboardController {
  private final SubscriptionRepository subscriptions;
  private final PlanRepository plans;
  private final InvoiceRepository invoices;
  private final ReconciliationService reconciliation;
  private final DashboardSummaryCache summaryCache;

  public DashboardController(
      SubscriptionRepository subscriptions,
      PlanRepository plans,
      InvoiceRepository invoices,
      ReconciliationService reconciliation,
      DashboardSummaryCache summaryCache) {
    this.subscriptions = subscriptions;
    this.plans = plans;
    this.invoices = invoices;
    this.reconciliation = reconciliation;
    this.summaryCache = summaryCache;
  }

  public record DashboardSummary(
      long activeSubscriptions,
      /** Monthly recurring revenue in cents, from ACTIVE subscriptions only. */
      long mrrCents,
      long openInvoices,
      long exceptionCount,
      double matchRate,
      /** p99 latency in ms, or null when no benchmark has been run yet. Never a guessed value. */
      Double p99LatencyMs) {}

  @Operation(
      summary = "Dashboard summary (MRR, match rate, counts)",
      description =
          "MRR and the active-subscription count are computed over the "
              + "caller's tenant only. Open-invoice / exception / match-rate figures "
              + "are not yet tenant-partitioned (ADR 0006) and are not claimed "
              + "per-tenant. p99LatencyMs is null until a benchmark has been run — "
              + "never a guessed value.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Dashboard summary",
        content = @Content(schema = @Schema(implementation = DashboardSummary.class))),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token")
  })
  @GetMapping("/summary")
  @PreAuthorize("isAuthenticated()")
  public DashboardSummary summary() {
    // Read-through cache (ADR-0010): 30 s TTL, Redis failure falls back to computing.
    // Money reads (balances, chain verification) are never cached — only this summary is.
    java.util.Optional<DashboardSummary> cached = summaryCache.get();
    if (cached.isPresent()) {
      return cached.get();
    }
    DashboardSummary computed = computeSummary();
    summaryCache.put(computed);
    return computed;
  }

  private DashboardSummary computeSummary() {
    // Honesty rule (see docs/load-test-results.md): no benchmark has been
    // run against this codebase yet, so p99 is null — "not measured" —
    // rather than a plausible-looking invented number. The target is
    // 300 ms; the value becomes real only when scripts/load-test.js
    // has been run and its output recorded in docs/load-test-results.md.
    // MRR: sum over ACTIVE subscriptions of plan price x quantity.
    // Annual plans count at their monthly equivalent (price / 12,
    // integer division — a documented rounding choice, not hidden).
    // With the demo seed: PRO 4999x2 + STARTER 1999x1 = 11997 cents
    // ($119.97); the SCALE_ANNUAL subscription is TRIALING, not ACTIVE.
    // Tenant scope: MRR and the active-subscription count are computed
    // over the caller's tenant only (TenantContext, from the JWT claim).
    // Open-invoice / exception / match-rate figures are not yet
    // tenant-partitioned (see TenantFilter / docs/security.md) and are
    // labelled as such there — they are not claimed per-tenant.
    long mrrCents = 0;
    java.util.List<Subscription> active =
        subscriptions.findByTenantIdAndStatus(TenantContext.get(), SubscriptionStatus.ACTIVE);
    for (Subscription sub : active) {
      long price =
          plans
              .findById(sub.getPlanCode())
              .map(
                  plan ->
                      plan.getBillingPeriod() == com.ledgerflow.billing.Plan.BillingPeriod.ANNUAL
                          ? plan.getAmountCents() / 12
                          : plan.getAmountCents())
              .orElse(0L);
      mrrCents = Math.addExact(mrrCents, Math.multiplyExact(price, sub.getQuantity()));
    }
    return new DashboardSummary(
        active.size(),
        mrrCents,
        invoices.findByStatus(com.ledgerflow.invoicing.InvoiceStatus.OPEN).size(),
        reconciliation.exceptions().size(),
        reconciliation.matchRate(),
        null);
  }
}
