package com.ledgerflow.meteringservice.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Service-to-service authentication for the metering service.
 *
 * <p>The metering service is internal-only (ClusterIP / Compose internal network; the dashboard
 * never calls it directly) and its only caller is the billing app. That caller authenticates with a
 * pre-shared service token in the {@code X-Service-Token} header, sent by {@code
 * MeteringServiceClient} from {@code LEDGERFLOW_METERING_SERVICE_TOKEN}.
 *
 * <p>This is deliberately NOT the user-JWT auth of the app (ADR 0013): the metering service has no
 * users, no roles, and no IdP; it has one caller, and the token names that caller. The token is a
 * fail-closed pre-shared secret: if none is configured, every {@code /api/v1/**} request is
 * rejected. Actuator health/info pass through so the platform can probe liveness without a token.
 *
 * <p>Honest limit: a pre-shared token is the right weight for a two-service portfolio deployment,
 * not for production. The production step is mTLS or a JWT service identity validated against the
 * app's JWKS — the token mechanism is the seam that step replaces, not something to extend (no
 * per-caller tokens, no token rotation protocol here). The token value comes from the environment /
 * a Secret, never from code or git.
 */
@Component
public class ServiceTokenAuthFilter extends OncePerRequestFilter {

  static final String HEADER = "X-Service-Token";
  static final String API_PREFIX = "/api/v1/";
  static final String ACTUATOR_PREFIX = "/actuator/";

  private static final Logger log = LoggerFactory.getLogger(ServiceTokenAuthFilter.class);

  private final String expectedToken;

  public ServiceTokenAuthFilter(
      @Value("${ledgerflow.metering.service-token:}") String expectedToken) {
    this.expectedToken = expectedToken == null ? "" : expectedToken;
    if (this.expectedToken.isBlank()) {
      log.error(
          "No metering service token configured "
              + "(LEDGERFLOW_METERING_SERVICE_TOKEN is blank) — "
              + "the metering service will reject all API calls. "
              + "Set the token in the split Compose override or the "
              + "ledgerflow-service-token Secret.");
    }
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String path = request.getRequestURI();
    if (path.startsWith(ACTUATOR_PREFIX)) {
      chain.doFilter(request, response);
      return;
    }
    if (!path.startsWith(API_PREFIX)) {
      // Nothing else is served by this service; deny rather than
      // fall through to a default handler.
      response.sendError(HttpServletResponse.SC_NOT_FOUND);
      return;
    }
    if (expectedToken.isBlank() || !matches(request.getHeader(HEADER))) {
      // One generic 401 for missing, wrong, and unconfigured
      // tokens alike: the response must not say which it was.
      response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
      response.setContentType("application/json");
      response.getWriter().write("{\"error\":\"unauthorized\"}");
      return;
    }
    chain.doFilter(request, response);
  }

  /** Constant-time comparison: the token check must not leak the token by timing. */
  private boolean matches(String presented) {
    if (presented == null) {
      return false;
    }
    byte[] expected = expectedToken.getBytes(StandardCharsets.UTF_8);
    byte[] actual = presented.getBytes(StandardCharsets.UTF_8);
    return MessageDigest.isEqual(expected, actual);
  }
}
