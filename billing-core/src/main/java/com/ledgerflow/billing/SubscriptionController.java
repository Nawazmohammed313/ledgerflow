package com.ledgerflow.billing;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * REST surface for billing-core. Idempotency is enforced by the app layer. Authorisation (see
 * docs/security.md): reads need any authenticated role; create/cancel need OWNER or ADMIN. The
 * tenant always comes from the JWT claim via TenantFilter — a caller can only create, list or
 * cancel subscriptions in their own tenant.
 */
@RestController
@RequestMapping("/api/v1/subscriptions")
@Tag(name = "Subscriptions")
@SecurityRequirement(name = "bearerAuth")
public class SubscriptionController {
  private final SubscriptionService service;

  public SubscriptionController(SubscriptionService service) {
    this.service = service;
  }

  @Operation(
      summary = "Create a subscription",
      description =
          "Creates a TRIALING subscription in the caller's tenant. "
              + "Send Idempotency-Key to make retries safe: a replay with the same key "
              + "returns the stored response instead of creating a second subscription.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "201",
        description = "Subscription created",
        content = @Content(schema = @Schema(implementation = Subscription.class))),
    @ApiResponse(
        responseCode = "400",
        description = "Validation failed (blank customerId/planCode, quantity < 1)"),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token"),
    @ApiResponse(responseCode = "403", description = "Caller lacks OWNER or ADMIN"),
    @ApiResponse(
        responseCode = "409",
        description = "Idempotency-Key already used with a different request")
  })
  @PostMapping
  @PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
  public ResponseEntity<Subscription> create(
      @Valid @RequestBody CreateSubscriptionRequest req, HttpServletRequest http) {
    return ResponseEntity.status(201)
        .body(service.create(req.customerId(), req.planCode(), req.quantity(), tenantOf(http)));
  }

  @Operation(
      summary = "List the tenant's subscriptions",
      description = "Tenant-scoped: only subscriptions in the caller's tenant are returned.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Subscriptions, newest first"),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token")
  })
  @GetMapping
  @PreAuthorize("isAuthenticated()")
  public List<Subscription> list(
      HttpServletRequest http,
      @Parameter(description = "Maximum rows returned (1-100)", example = "100")
          @RequestParam(defaultValue = "100")
          int limit) {
    // Bounded: the old unbounded list could return the whole tenant table.
    int capped = Math.max(1, Math.min(limit, 100));
    return service.listForTenant(tenantOf(http)).stream().limit(capped).toList();
  }

  /** Cursor-paginated list (ADR-0014). Stable under concurrent inserts; see CursorPage. */
  @Operation(
      summary = "List subscriptions, cursor-paginated",
      description =
          "The scalable read path for large tenants: an opaque cursor "
              + "(pass back nextCursor verbatim) instead of an offset, so concurrent "
              + "inserts can neither skip nor double-deliver a row.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Page of subscriptions with nextCursor"),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token")
  })
  @GetMapping("/page")
  @PreAuthorize("isAuthenticated()")
  public CursorPage.Page<Subscription> page(
      HttpServletRequest http,
      @Parameter(description = "Page size (1-100)", example = "50")
          @RequestParam(defaultValue = "50")
          int limit,
      @Parameter(
              description =
                  "Opaque cursor from a previous page's nextCursor; omit for the first page")
          @RequestParam(required = false)
          String cursor) {
    return service.listForTenant(tenantOf(http), limit, cursor);
  }

  private static String tenantOf(HttpServletRequest http) {
    Object tenant = http.getAttribute("ledgerflow.tenantId");
    return tenant instanceof String s && !s.isBlank() ? s : "demo-tenant";
  }

  @Operation(
      summary = "Cancel a subscription",
      description =
          "Schedules cancellation at period end (status stays unchanged until then). "
              + "Cancelling an already-CANCELLED subscription is a 409.")
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Subscription with cancelAtPeriodEnd set",
        content = @Content(schema = @Schema(implementation = Subscription.class))),
    @ApiResponse(responseCode = "401", description = "Missing or invalid Bearer token"),
    @ApiResponse(responseCode = "403", description = "Caller lacks OWNER or ADMIN"),
    @ApiResponse(
        responseCode = "404",
        description = "No subscription with this id in the caller's tenant"),
    @ApiResponse(responseCode = "409", description = "Illegal state transition (already CANCELLED)")
  })
  @PostMapping("/{id}/cancel")
  @PreAuthorize("hasAnyRole('OWNER', 'ADMIN')")
  public Subscription cancel(@PathVariable String id, HttpServletRequest http) {
    return service.cancel(tenantOf(http), id);
  }
}
