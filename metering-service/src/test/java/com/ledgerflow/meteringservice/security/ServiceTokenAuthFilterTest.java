package com.ledgerflow.meteringservice.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Service-token filter, tested without a server: the filter is a plain servlet filter, so
 * MockHttpServletRequest/Response plus a mocked chain are the whole harness. Written in a VM
 * without Java/Maven — run {@code mvn test} before claiming a green build.
 */
class ServiceTokenAuthFilterTest {

  private MockHttpServletResponse call(ServiceTokenAuthFilter filter, String path, String token)
      throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
    if (token != null) {
      request.addHeader(ServiceTokenAuthFilter.HEADER, token);
    }
    MockHttpServletResponse response = new MockHttpServletResponse();
    FilterChain chain = mock(FilterChain.class);
    filter.doFilter(request, response, chain);
    if (response.getStatus() == 200) {
      verify(chain).doFilter(request, response);
    } else {
      verify(chain, never()).doFilter(request, response);
    }
    return response;
  }

  @Test
  void correctTokenPasses() throws Exception {
    MockHttpServletResponse response =
        call(new ServiceTokenAuthFilter("s3cr3t"), "/api/v1/metering/events", "s3cr3t");
    assertEquals(200, response.getStatus());
  }

  @Test
  void missingTokenIsUnauthorized() throws Exception {
    MockHttpServletResponse response =
        call(new ServiceTokenAuthFilter("s3cr3t"), "/api/v1/metering/events", null);
    assertEquals(401, response.getStatus());
    assertTrue(response.getContentAsString().contains("unauthorized"));
  }

  @Test
  void wrongTokenIsUnauthorized() throws Exception {
    MockHttpServletResponse response =
        call(new ServiceTokenAuthFilter("s3cr3t"), "/api/v1/metering/events", "wrong");
    assertEquals(401, response.getStatus());
  }

  @Test
  void unconfiguredTokenRejectsEverything() throws Exception {
    // Fail closed: no token configured means no API call is trusted,
    // even one carrying a header.
    MockHttpServletResponse response =
        call(new ServiceTokenAuthFilter(""), "/api/v1/metering/events", "anything");
    assertEquals(401, response.getStatus());
  }

  @Test
  void actuatorHealthPassesWithoutToken() throws Exception {
    MockHttpServletResponse response =
        call(new ServiceTokenAuthFilter("s3cr3t"), "/actuator/health", null);
    assertEquals(200, response.getStatus());
  }

  @Test
  void nonApiPathsAreNotFound() throws Exception {
    MockHttpServletResponse response =
        call(new ServiceTokenAuthFilter("s3cr3t"), "/something-else", "s3cr3t");
    assertEquals(404, response.getStatus());
  }
}
