package com.ledgerflow.app.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerflow.app.web.TenantContext;
import com.ledgerflow.app.web.TenantFilter;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Tenant resolution when the request is authenticated: the JWT claim wins, a conflicting header is
 * 403, and a token without a tenant claim cannot reach tenant endpoints. (The unauthenticated
 * header behaviour is covered by the existing {@code TenantFilterTest}.)
 */
class TenantFilterAuthTest {

  private final TenantFilter filter = new TenantFilter();

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
    TenantContext.clear();
  }

  private void authenticate(String tenantId, List<String> roles) {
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
    SecurityContextHolder.getContext()
        .setAuthentication(new JwtAuthenticationToken(builder.build()));
  }

  @Test
  void claimTenantIsUsedEvenWithoutAHeader() throws Exception {
    authenticate("acme-corp", List.of("OWNER"));
    MockHttpServletRequest req = new MockHttpServletRequest();
    req.setRequestURI("/api/v1/subscriptions");
    MockHttpServletResponse res = new MockHttpServletResponse();
    final String[] seen = new String[1];
    filter.doFilter(
        req,
        res,
        (request, response) -> {
          seen[0] = TenantContext.get();
        });
    assertThat(res.getStatus()).isEqualTo(200);
    assertThat(seen[0]).isEqualTo("acme-corp");
    assertThat(req.getAttribute("ledgerflow.tenantId")).isEqualTo("acme-corp");
  }

  @Test
  void matchingHeaderIsAccepted() throws Exception {
    authenticate("acme-corp", List.of("OWNER"));
    MockHttpServletRequest req = new MockHttpServletRequest();
    req.addHeader("X-Tenant-Id", "acme-corp");
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter(req, res, new MockFilterChain());
    assertThat(res.getStatus()).isEqualTo(200);
  }

  @Test
  void conflictingHeaderIs403() throws Exception {
    authenticate("acme-corp", List.of("OWNER"));
    MockHttpServletRequest req = new MockHttpServletRequest();
    req.setRequestURI("/api/v1/subscriptions");
    req.addHeader("X-Tenant-Id", "other-tenant");
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter(req, res, new MockFilterChain());
    assertThat(res.getStatus()).isEqualTo(403);
  }

  @Test
  void tokenWithoutTenantClaimIs403OnApiPaths() throws Exception {
    authenticate(null, List.of("READ_ONLY"));
    MockHttpServletRequest req = new MockHttpServletRequest();
    req.setRequestURI("/api/v1/subscriptions");
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter(req, res, new MockFilterChain());
    assertThat(res.getStatus()).isEqualTo(403);
  }
}
