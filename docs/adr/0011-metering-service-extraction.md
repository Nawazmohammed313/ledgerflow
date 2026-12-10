# ADR 0011 — Metering extracted as its own service

- Status: Accepted (implemented — split profile; monolith shape remains the default)
- Date: 2026-12-10
- Parent: ADR 0010 (service boundaries)

## Context

Usage ingestion is the highest-volume, spikiest, most machine-driven
workload in LedgerFlow, and the least money-critical per event: a
single usage event is a fact to be recorded, not a payment to be
settled. In the modular monolith it shared a process, a thread pool,
and a connection pool with subscription creation and invoice payment.
A metering flood — or a poison event stalling the metering consumer —
could therefore degrade the flows that move money. ADR 0010 decided
metering is the first split; this ADR records how it was done.

## Decision

- **New deployable: `metering-service`** (Maven module
  `metering-service/`, Spring Boot 3, Java 21, port 8081). It depends
  on the existing `metering` library module — the domain code did not
  move and did not fork; the service is a thin deployable shell
  (application entry point, configuration, Kafka consumer adapter)
  around the same `MeteringService`, `UsageEvent`, and
  `MeteringController` the monolith already tested.
- **Own database:** `ledgerflow_metering` on its own Postgres service
  (`postgres-metering` in Compose, port 5433 externally). One table,
  `usage_events`, migrated by the service's own Flyway history
  (`db/migration/metering/V1__usage_events.sql`). The app's `V1`
  migration still creates `usage_events` in the shared DB for the
  monolith shape; the two histories are independent by design — the
  split shape never runs the app's metering tables, and the monolith
  shape never runs the service's.
- **Own Kafka consumer:** `MeteringUsageConsumer` in the service
  consumes `metering.usage` with the same retry (3 attempts,
  exponential backoff) + DLQ (`metering.usage.dlq`) semantics as the
  in-app consumer it replaces, in the same consumer group
  (`ledgerflow-metering`) so the two shapes are never both consuming.
  The in-app consumer is gated by
  `ledgerflow.metering.consumer.enabled` (default `true`); the split
  Compose override sets it to `false` in the app.
- **Own REST surface:** the service exposes the same metering API
  (`POST /api/v1/metering/events`, `GET /api/v1/metering/
  subscriptions/{id}/usage`) on port 8081, plus
  `/actuator/health` (liveness + readiness) and
  `/actuator/prometheus`.
- **Billing side client:** `MeteringServiceClient` in
  `ledgerflow-app` calls the service over REST for usage totals
  (read-only). Timeouts: connect 500 ms, read 2 s. Retries: max 2,
  exponential backoff with jitter, 5xx / I/O only. Circuit breaker:
  5 consecutive failures open for 30 s, then a half-open probe.
  While the breaker is open, or after retries are exhausted, the
  client throws `MeteringUnavailableException` (HTTP 503 from the
  usage-query endpoint) and billing callers degrade — a billing
  write is never failed because a metering read failed.
- **Two runnable shapes, both real:** default `docker compose up`
  runs the monolith (metering in-process, shared DB). `docker compose
  -f docker-compose.yml -f docker-compose.split.yml --profile split
  up` runs the split shape (app + metering-service + two Postgres
  services). The split is opt-in so the default local run stays one
  command and so the monolith shape keeps working for anyone who
  does not need the split.

## Alternatives considered

- **Move the domain code into the service (rejected):** copying
  `MeteringService` into a new module would fork the logic and let
  the two copies drift. The library module stays the single home of
  the domain; the service is deployment, not a second implementation.
- **Keep the Kafka consumer in the app and only split the REST API
  (rejected):** the consumer is where the failure-isolation benefit
  lives — a stalled consumer in the app still shares the app's fate.
  The consumer moves with the service.
- **Shared database for the split (rejected):** see ADR 0010 — a
  split on a shared database is a distributed monolith.
- **Synchronous billing → metering ingest on the write path
  (rejected):** billing never POSTs usage to metering synchronously.
  Usage arrives at metering via its own REST endpoint or via Kafka;
  billing only *reads* totals, and only when it needs a price.

## Addendum — authentication between the services (2026-12-10)

The metering service's read endpoint gained user authentication in
the app's auth work (ADR 0013): `MeteringController.total()` requires
an authenticated caller. A split shape that called it without
credentials would therefore get a 401 — the split would be broken by
the auth pass, not by the network. The boundary auth is therefore:

- **User auth stays in the app.** Operators call the app with a JWT;
  `MeteringUsageController` (the billing-side proxy) requires an
  authenticated user, like every other app read.
- **Service-to-service auth is a pre-shared token.**
  `MeteringServiceClient` sends `X-Service-Token` (from
  `LEDGERFLOW_METERING_SERVICE_TOKEN`); the metering service
  enforces it in `ServiceTokenAuthFilter` (constant-time comparison,
  one generic 401 for missing/wrong/unconfigured, actuator health
  public). If no token is configured the service fails closed.
- **Why a token, not the user JWT:** the metering service has no
  users, no roles, and no IdP; it has one caller. Propagating the
  operator's JWT would couple the service to user identity it never
  uses. The production step is mTLS or a JWT service identity
  validated against the app's JWKS — the token is the seam that step
  replaces, and it is documented as dev-weight, not production auth.
- **Spring Security auto-configuration is excluded** in the metering
  service (`MeteringServiceApplication`): the parent pom puts
  spring-boot-starter-security on every module's classpath, and
  without the exclusion Boot would install its default chain (a
  generated password locking every endpoint, including health). The
  `@PreAuthorize` on `MeteringController` is therefore enforced only
  where method security is enabled (the app); in the metering service
  the filter is the enforcement point. This is stated here so nobody
  "fixes" the exclusion and locks the service by accident.

## Consequences

- Metering can be scaled (replicas, consumer concurrency) and
  deployed independently of billing. Its outage degrades usage
  queries to 503; it does not block subscriptions, invoices, or
  ledger postings.
- The monolith shape is still the default and still fully working;
  the split is a deployment choice, not a flag day.
- Cost: a second Postgres service and a second deployment in the
  split shape, and one more client (with its breaker) to maintain.
  The client is covered by unit tests (`MeteringServiceClientTest`,
  `ServiceCircuitBreakerTest`) that run without Kafka or Postgres.
- Known limitation: usage totals are eventually consistent across
  the split in the same way they always were — a usage event lands
  in metering, and a billing read immediately after may not yet see
  it if the event arrived via Kafka. Billing prices from the last
  *confirmed* total, never from a guessed one.
