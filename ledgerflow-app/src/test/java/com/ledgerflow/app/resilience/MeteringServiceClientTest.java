package com.ledgerflow.app.resilience;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ledgerflow.app.resilience.ServiceCircuitBreaker.State;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * MeteringServiceClient against a real local HTTP server (JDK built-in {@link HttpServer}, no mocks
 * of the HTTP layer and no Kafka/Postgres needed). Written in a VM without Java/Maven — run {@code
 * mvn test} before claiming a green build.
 */
class MeteringServiceClientTest {

  private HttpServer server;
  private String baseUrl;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    server.start();
  }

  @AfterEach
  void stopServer() {
    if (server != null) {
      server.stop(0);
    }
  }

  private static void respond(com.sun.net.httpserver.HttpExchange ex, int status, String body)
      throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    ex.getResponseHeaders().set("Content-Type", "application/json");
    ex.sendResponseHeaders(status, bytes.length);
    try (OutputStream out = ex.getResponseBody()) {
      out.write(bytes);
    }
  }

  private MeteringServiceClient client(int maxRetries) {
    return new MeteringServiceClient(
        baseUrl,
        500,
        2000,
        maxRetries,
        new ServiceCircuitBreaker(5, Duration.ofSeconds(30)),
        1L,
        "");
  }

  @Test
  void successReturnsTotal() throws IOException {
    server.createContext(
        "/api/v1/metering/subscriptions/sub_1/usage", ex -> respond(ex, 200, "1500"));
    assertEquals(1500L, client(0).totalUsage("sub_1", "api_calls"));
  }

  @Test
  void transient500IsRetriedThenSucceeds() throws IOException {
    AtomicInteger calls = new AtomicInteger();
    server.createContext(
        "/api/v1/metering/subscriptions/sub_1/usage",
        ex -> {
          if (calls.incrementAndGet() == 1) {
            respond(ex, 500, "boom");
          } else {
            respond(ex, 200, "42");
          }
        });
    assertEquals(42L, client(2).totalUsage("sub_1", "api_calls"));
    assertEquals(2, calls.get());
  }

  @Test
  void persistent500TripsBreakerAndThrowsUnavailable() throws IOException {
    AtomicInteger calls = new AtomicInteger();
    server.createContext(
        "/api/v1/metering/subscriptions/sub_1/usage",
        ex -> {
          calls.incrementAndGet();
          respond(ex, 500, "boom");
        });
    MeteringServiceClient c =
        new MeteringServiceClient(
            baseUrl, 500, 2000, 1, new ServiceCircuitBreaker(1, Duration.ofSeconds(30)), 1L, "");
    assertThrows(MeteringUnavailableException.class, () -> c.totalUsage("sub_1", "api_calls"));
    assertEquals(2, calls.get()); // initial + 1 retry, then give up
    assertEquals(State.OPEN, c.getCircuitState());
    // Breaker open: no further network call is made.
    assertThrows(MeteringUnavailableException.class, () -> c.totalUsage("sub_1", "api_calls"));
    assertEquals(2, calls.get());
  }

  @Test
  void badRequestIsNotRetried() throws IOException {
    AtomicInteger calls = new AtomicInteger();
    server.createContext(
        "/api/v1/metering/subscriptions/sub_1/usage",
        ex -> {
          calls.incrementAndGet();
          respond(ex, 400, "bad metric");
        });
    assertThrows(IllegalArgumentException.class, () -> client(2).totalUsage("sub_1", "api_calls"));
    assertEquals(1, calls.get());
  }

  @Test
  void readTimeoutIsUnavailable() throws IOException {
    server.createContext(
        "/api/v1/metering/subscriptions/sub_1/usage",
        ex -> {
          try {
            Thread.sleep(2000);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          respond(ex, 200, "1");
        });
    MeteringServiceClient c =
        new MeteringServiceClient(
            baseUrl, 500, 200, 0, new ServiceCircuitBreaker(5, Duration.ofSeconds(30)), 1L, "");
    assertThrows(MeteringUnavailableException.class, () -> c.totalUsage("sub_1", "api_calls"));
  }

  @Test
  void serviceTokenIsSentWhenConfigured() throws IOException {
    // Service-to-service auth (ADR 0011 addendum): the client sends
    // X-Service-Token, and sends nothing when no token is configured.
    AtomicInteger authed = new AtomicInteger();
    server.createContext(
        "/api/v1/metering/subscriptions/sub_1/usage",
        ex -> {
          if ("s3cr3t-token".equals(ex.getRequestHeaders().getFirst("X-Service-Token"))) {
            authed.incrementAndGet();
          }
          respond(ex, 200, "7");
        });
    MeteringServiceClient c =
        new MeteringServiceClient(
            baseUrl,
            500,
            2000,
            0,
            new ServiceCircuitBreaker(5, Duration.ofSeconds(30)),
            1L,
            "s3cr3t-token");
    assertEquals(7L, c.totalUsage("sub_1", "api_calls"));
    assertEquals(1, authed.get());

    MeteringServiceClient anonymous = client(0);
    assertEquals(7L, anonymous.totalUsage("sub_1", "api_calls"));
    assertEquals(1, authed.get()); // no token header on the second call
  }

  @Test
  void blankArgumentsRejectedWithoutNetworkCall() throws IOException {
    AtomicInteger calls = new AtomicInteger();
    server.createContext(
        "/",
        ex -> {
          calls.incrementAndGet();
          respond(ex, 200, "0");
        });
    assertThrows(IllegalArgumentException.class, () -> client(0).totalUsage(" ", "api_calls"));
    assertThrows(IllegalArgumentException.class, () -> client(0).totalUsage("sub_1", ""));
    assertEquals(0, calls.get());
  }

  @Test
  void serverDownIsUnavailableNotAnErrorEnvelope() {
    // Point at a port nothing listens on: connection refused must
    // surface as MeteringUnavailableException (503 upstream), never
    // as a raw ResourceAccessException leaking to callers.
    MeteringServiceClient c =
        new MeteringServiceClient(
            "http://127.0.0.1:1",
            200,
            200,
            0,
            new ServiceCircuitBreaker(5, Duration.ofSeconds(30)),
            1L,
            "");
    MeteringUnavailableException e =
        assertThrows(MeteringUnavailableException.class, () -> c.totalUsage("sub_1", "api_calls"));
    assertTrue(e.getMessage().contains("unavailable"));
  }
}
