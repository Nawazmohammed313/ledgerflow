package com.ledgerflow.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerflow.app.web.TenantContext;
import com.ledgerflow.app.web.TenantFilter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Tenant resolution: header wins, missing header defaults, bad values are rejected, context is
 * cleared.
 */
class TenantFilterTest {
  private final TenantFilter filter = new TenantFilter();

  @Test
  void headerTenantIsResolved() throws Exception {
    MockHttpServletRequest req = new MockHttpServletRequest();
    req.addHeader("X-Tenant-Id", "acme-corp");
    MockHttpServletResponse res = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();
    final String[] seen = new String[1];
    // Capture the tenant visible inside the chain via the request attribute.
    filter.doFilter(
        req,
        res,
        (request, response) -> {
          seen[0] = (String) request.getAttribute("ledgerflow.tenantId");
          assertThat(TenantContext.get()).isEqualTo("acme-corp");
        });
    assertThat(res.getStatus()).isEqualTo(200);
    assertThat(seen[0]).isEqualTo("acme-corp");
    assertThat(TenantContext.get())
        .isEqualTo(TenantContext.DEFAULT_TENANT); // cleared after request
  }

  @Test
  void missingHeaderDefaultsToDemoTenant() throws Exception {
    MockHttpServletRequest req = new MockHttpServletRequest();
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter(req, res, new MockFilterChain());
    assertThat(req.getAttribute("ledgerflow.tenantId")).isEqualTo("demo-tenant");
  }

  @Test
  void invalidTenantIsRejected() throws Exception {
    MockHttpServletRequest req = new MockHttpServletRequest();
    req.addHeader("X-Tenant-Id", "evil tenant!");
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter(req, res, new MockFilterChain());
    assertThat(res.getStatus()).isEqualTo(400);
  }

  /**
   * Injection-shaped tenant ids are rejected at the edge by the same allowlist ([a-zA-Z0-9_-], max
   * 64 chars): a tenant id can never be a SQL fragment, a path traversal, or a header-injection
   * payload. The repository layer adds a second line of defence — every query is a Spring Data
   * derived query with bound parameters (see SubscriptionTenantIsolationTest).
   */
  @Test
  void injectionShapedTenantIdsAreRejected() throws Exception {
    String[] hostile = {
      "' OR '1'='1",
      "acme'; DROP TABLE subscriptions; --",
      "../../etc/passwd",
      "acme-corp\nX-Injected: true",
      "a".repeat(65)
    };
    for (String tenant : hostile) {
      MockHttpServletRequest req = new MockHttpServletRequest();
      req.addHeader("X-Tenant-Id", tenant);
      MockHttpServletResponse res = new MockHttpServletResponse();
      final boolean[] chainRan = {false};
      filter.doFilter(req, res, (request, response) -> chainRan[0] = true);
      assertThat(res.getStatus()).as("tenant <%s>", tenant).isEqualTo(400);
      assertThat(chainRan[0]).as("tenant <%s>", tenant).isFalse();
      assertThat(TenantContext.get()).isEqualTo(TenantContext.DEFAULT_TENANT);
    }
  }
}
