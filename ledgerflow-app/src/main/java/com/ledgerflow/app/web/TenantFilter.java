package com.ledgerflow.app.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.regex.Pattern;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Resolves the tenant for each request. The JWT's {@code tenant_id} claim is authoritative whenever
 * the request is authenticated (the security filter chain runs before this filter, so an
 * authenticated {@code /api/v1/**} request always carries one):
 *
 * <ul>
 *   <li>Claim present: that tenant is used. An {@code X-Tenant-Id} header, if also sent, must equal
 *       the claim — a mismatch is 403, because the header is now only a consistency check, never a
 *       way to choose a tenant.
 *   <li>Claim absent on an {@code /api/v1/**} request: 403. Services must never guess a tenant.
 *   <li>No authentication at all (public endpoints, or direct unit tests of this filter): the old
 *       header behaviour applies — header, else the demo tenant — because the security filter chain
 *       is the gate that keeps unauthenticated callers off the API; this filter does not
 *       re-implement it.
 * </ul>
 *
 * The resolved id is set on TenantContext and on the request attribute "ledgerflow.tenantId" (read
 * by SubscriptionController), and cleared in a finally block so pooled threads never leak tenants.
 *
 * <p>Scope (honest boundary, ADR 0006): tenant scoping is enforced on subscription reads/writes and
 * on the dashboard's MRR figure. Ledger, invoicing and reconciliation rows are not yet
 * tenant-partitioned — they run under the demo tenant and are authenticated + role-gated, but a
 * second tenant's rows are not separated there. Full tenant partitioning of those tables is a
 * roadmap item (V4 migration), not a claim.
 */
@Component
@Order(1)
public class TenantFilter extends OncePerRequestFilter {
  static final String HEADER = "X-Tenant-Id";
  static final String ATTRIBUTE = "ledgerflow.tenantId";

  /** Tenant ids are 1-64 chars of letters, digits, '-' or '_'. */
  private static final int MAX_TENANT_ID_LENGTH = 64;

  private static final Pattern TENANT_ID_PATTERN = Pattern.compile("[a-zA-Z0-9_-]+");

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String tenant = resolveTenant(request, response);
    if (tenant == null) {
      return; // An error response has already been sent.
    }
    TenantContext.set(tenant);
    request.setAttribute(ATTRIBUTE, tenant);
    try {
      chain.doFilter(request, response);
    } finally {
      TenantContext.clear();
    }
  }

  /**
   * Resolves the tenant for this request, or returns {@code null} after sending a 400/403 when the
   * request cannot be trusted with any tenant.
   */
  private String resolveTenant(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    Jwt jwt = auth != null && auth.getPrincipal() instanceof Jwt j ? j : null;
    return jwt != null
        ? resolveFromJwt(jwt, request, response)
        : resolveFromHeader(request, response);
  }

  private String resolveFromJwt(Jwt jwt, HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    String claimTenant = jwt.getClaimAsString("tenant_id");
    if (claimTenant == null || claimTenant.isBlank()) {
      if (request.getRequestURI().startsWith("/api/v1/")) {
        writeForbidden(response, "This token carries no tenant.");
        return null;
      }
      return TenantContext.DEFAULT_TENANT;
    }
    if (!isValidTenantId(claimTenant)) {
      response.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid tenant in token");
      return null;
    }
    String header = request.getHeader(HEADER);
    if (header != null && !header.isBlank() && !header.equals(claimTenant)) {
      writeForbidden(response, "X-Tenant-Id does not match the token tenant.");
      return null;
    }
    return claimTenant;
  }

  private String resolveFromHeader(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    String header = request.getHeader(HEADER);
    if (header == null || header.isBlank()) {
      return TenantContext.DEFAULT_TENANT;
    }
    if (!isValidTenantId(header)) {
      response.sendError(
          HttpServletResponse.SC_BAD_REQUEST,
          "Invalid X-Tenant-Id: 1-64 chars, letters, digits, '-' or '_'");
      return null;
    }
    return header;
  }

  private static boolean isValidTenantId(String tenantId) {
    return tenantId.length() <= MAX_TENANT_ID_LENGTH
        && TENANT_ID_PATTERN.matcher(tenantId).matches();
  }

  private static void writeForbidden(HttpServletResponse response, String message)
      throws IOException {
    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
    response.setContentType("application/json");
    response.getWriter().write("{\"error\":\"forbidden\",\"message\":\"" + message + "\"}");
  }
}
