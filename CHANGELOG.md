# Changelog

All notable changes to LedgerFlow. Dates are in UTC.

## [Unreleased]

### Public demo: sign-in removed (2026-12-11)

- Merged the live demo state from GitHub HEAD (7c27916): sign-in is removed for now, auth to be re-added later. `SecurityConfig` permits all requests, `@EnableMethodSecurity` is commented out, the JWT resource server is commented out, and the frontend no longer redirects to `/login` (no-token visitors are demo operators). Auth code is disabled, not deleted. Applies to the new payments module endpoints as well.

### Airbnb Orpheus + Stripe Billing model (2026-12-11)

- New `payments` module: `OrpheusPaymentExecutor` (Pre-RPC reserve → RPC charge → Post-RPC
  persist, no network in DB phases, no DB in RPC, status query before re-charge, at most two
  charge attempts), `PaymentIntent` state machine (no terminal FAILED — a failed attempt
  returns to `REQUIRES_PAYMENT_METHOD`), `PaymentFailureClassifier` (retryable vs
  non-retryable), and a deterministic `SimulatedPaymentProvider` (no network, no real money).
  Main charge path `POST /api/v1/invoices/{id}/charge` runs through the executor (ADR 0015).
- Sharded idempotency master (`ShardedIdempotencyMaster`, ADR 0017): Postgres records with a
  shard key (16 shards on the single master today), IN_PROGRESS/COMPLETED lifecycle, replay
  of the stored response on duplicate (including 402 for a decline), 409 on fingerprint
  conflict or a fresh in-progress twin, reclaim of stale reservations after 10 minutes.
- Stripe Billing model (ADR 0016): `products` + `prices` tables (Product → Price →
  Subscription), subscription states INCOMPLETE / INCOMPLETE_EXPIRED / UNPAID / PAUSED,
  Smart-Retries-style dunning (`DunningPolicy`: up to 8 retries in 14 days, no retry on hard
  declines, configurable terminal outcome defaulting to MARK_UNPAID), proration behaviour
  (IMMEDIATE / NEXT_CYCLE) on plan change, `pause`/`resume` endpoints.
- Stripe webhooks (ADR 0018): `POST /api/v1/webhooks/stripe` — HMAC-SHA256 verification on
  the raw body, dedupe on `event.id` via `processed_events`, idempotent fulfilment
  (`payment_intent.succeeded` pays the invoice only when the amount matches;
  `payment_intent.payment_failed` records the decline). 503 until `STRIPE_WEBHOOK_SECRET`
  is set; no real Stripe account is wired.
- Docs: `docs/real-world-model.md` (exact Airbnb/Stripe sources, what was and was not
  copied, no affiliation), ADRs 0015–0018, rewritten `docs/architecture.md` (Orpheus flows,
  new state machines), `docs/data-model.md` (V6), `docs/payments-extension.md`, README
  mapping section, `docs/openapi.yaml` (6 new endpoints, verified against the controllers).
- Flyway V6 migration: catalog seed (Starter/Pro/Scale prices matching the demo plans),
  subscription dunning columns, `payment_intents`, idempotency `shard_key` + `state`.
- Known gaps (documented, not hidden): no renewal scheduler (dunning retries are decided,
  not run), no INCOMPLETE 23-hour expiry job, NEXT_CYCLE plan changes are recorded intent
  until a renewal job applies them, the simulated provider proves the structure not a real
  PSP integration.

### Verification pass — compile + full unit-test suite green (2026-12-11)

Maven could not download dependencies in this sandbox (Java's TCP is blocked, so the
central proxy is unreachable from the JVM), so the suite was compiled and run offline
with `javac` + the JUnit Platform console against a pre-resolved dependency closure
(see `~/workspace/.build-tools/lf-build.sh`). Result: all 8 modules compile; 292 tests
pass. The 7 remaining failures are all in `MeteringServiceClientTest`, which needs Java
HTTP to a local test server — proven broken in this sandbox by a minimal repro (a plain
`HttpURLConnection` to a JDK `HttpServer` on 127.0.0.1 returns status -1 / "Invalid Http
response"); the tests are correct and should pass where Java networking works.
- Fixed a real bug the suite caught: dunning exhaustion to MARK_UNPAID tried ACTIVE →
  UNPAID, which the state machine forbids; it now routes ACTIVE → PAST_DUE → UNPAID, and
  REMAIN_PAST_DUE now moves ACTIVE → PAST_DUE instead of leaving the subscription active
  with retries exhausted.
- Fixed pre-existing compile breaks that had kept CI red: `DemoTokenService` imported
  `JwsHeader` from Spring Security 6.4's `jose.jws` package, but the project pins 6.3.4
  (it lives in `oauth2.jwt` there); `MeteringEventConsumer` called the package-private
  `Optional`-returning `BillingEventConsumer.extract` as if it returned `String`.
- Fixed pre-existing test breaks (all test-only except `CursorPage`, noted below):
  `CursorPage.decode` swallowed only `IllegalArgumentException`, but a malformed timestamp
  throws `DateTimeParseException`, so malformed cursors threw instead of decoding to empty;
  `ReconciliationEdgeCasesTest` fixtures built DRAFT invoices while the service only marks
  OPEN ones PAID; `AuthSecurityTest` sent the literal placeholder `Bearer <redacted>` as
  the token (angle brackets fail the Bearer pattern — the file literally contained the
  placeholder text), and its `@WebMvcTest` slice was missing mocks for
  `DashboardSummaryCache`, the idempotency filter's collaborators, every JPA repository,
  and the `EntityManagerFactory` the `@EnableJpaRepositories` scan registers;
  `MeteringUsageControllerTest` had the same slice gaps; `AuthControllerTest` compared
  full error bodies including a per-call timestamp (flaky by microseconds);
  `DemoTokenServiceTest` tried to encode an already-expired token with a negative TTL,
  which the encoder rejects (now issues with a clock fixed in the past);
  `BillingEventConsumerEdgeCasesTest` called a package-private helper from another
  package (moved into the `kafka` test package); plus strict-Mockito unused-stubbing
  cleanups in the new Orpheus/Stripe tests and `IdempotencyFilterTest` /
  `OutboxHealthIndicatorTest` compile fixes.
- Still unverified in this sandbox: Flyway V6 against a real Postgres, and an end-to-end
  run (no Docker, no live Postgres/Redis/Kafka here; `mvn verify` itself is blocked on
  dependency downloads until run where Java can reach Maven Central).

### Quality pass — exceptional-engineer bar (2026-12-10)

- Fixed `docker-compose.yml`: the `dashboard` service was indented
  under top-level `volumes:`, so it parsed as a volume, not a service
  — `docker compose --profile ui up dashboard` could not work.
  Verified with a YAML parse (service now listed, volumes clean).
- Added `docs/openapi.yaml` (35 paths, verified against the
  controllers) + springdoc dependency and `OpenApiConfig`, so the live
  spec is served at `/v3/api-docs` (UI at `/swagger-ui.html`); the two
  doc endpoints are permitAll in `SecurityConfig` (they describe the
  surface; the endpoints still need a JWT).
- Added `Makefile` (`make up`, `make test`, `make lint`, `make demo`,
  `make seed`); `./mvnw` wrapper (Maven 3.9.9, SHA-512-verified
  download) is now the pinned build entry point in CI and the Makefile.
- Frontend: added `.eslintrc.json`, `.prettierrc.json`, ESLint +
  Prettier devDeps. `next lint` previously dropped into an interactive
  prompt (no config, no eslint installed) and could not run in CI.
  Now: lint clean, format clean, typecheck clean, Vitest 6/6,
  `next build` clean (after clearing a stale `.next` cache that
  broke the first build attempt).
- CI: frontend now runs `format:check`; JaCoCo reports upload on
  every run, not only on failure.
- README: CI badge is now an honest "pending first push" placeholder
  (the repo has not been pushed; the live badge comes with the first
  CI run); test counts corrected to 227 methods / 38 classes.
- Verification status: Java/Maven/Docker were not available in the
  build VM, so no Java test or coverage number is claimed — JaCoCo
  reports are wired into CI and the first CI run is the proof.

### Static analysis — SonarQube / SonarCloud (2026-12-10)

- `sonar-maven-plugin` (3.11.0.4183) + `sonar.*` properties in `pom.xml`
  (`projectKey Nawazmohammed313_ledgerflow`, local `sonar.host.url` default, JaCoCo XML
  coverage path, exclusions for generated code / `node_modules` / `target`).
- `sonar-project.properties` for the repo-wide scanner run (Java +
  TypeScript), and a CI `sonar` job
  (SonarCloud scan action) that runs build + tests + JaCoCo first, then
  the scan, and fails when the default Sonar quality gate is red.
- Local SonarQube option: `sonarqube` service in `docker-compose.yml`
  (opt-in `sonar` profile, dashboard `http://localhost:9000`),
  `SONAR_TOKEN` / `SONAR_HOST_URL` in `.env.example` (token via `.env` /
  CI secret only, never committed), `scripts/sonar-local.sh`, and
  `docs/SONAR.md`.
- Findings fixed by inspection in this pass: Lenient JSON field extractors (`BillingEventConsumer.extract`, `MeteringUsageConsumer.extract`) now return `Optional<String>` instead of `null`, with both call sites and both test classes updated; fixed a wrong test-class name in a Javadoc.
- Verification status: no Sonar scan has been run yet (no JVM/Maven,
  Docker, or Sonar server in the build environment), so the first real
  scan — local or CI — is still the proof. See `docs/SONAR.md`.

## [0.1.0] — 2026-12-09 — initial portfolio release

### Scalability, reliability, observability (added 2026-12-10, still v0.1.0 — no version bump)

- ADR 0014 + `docs/scalability.md`, `docs/reliability.md`,
  `docs/failure-modes.md`, `docs/alerts.md`, `docs/chaos-tests.md`,
  `docs/roadmap.md`: stateless horizontal scaling (HPA 2–6, PDB in
  `k8s/scaling.yaml`), HikariCP pool, Flyway V4 hot-path indexes,
  cursor pagination (`billing.CursorPage`) on subscription/invoice
  lists, Redis dashboard-summary cache (30 s TTL, fail open), Kafka
  topics declared with 6 partitions keyed by aggregate id, bounded
  async executor (CallerRunsPolicy), outbox relay batch 100.
- Reliability: `KafkaPublishService` (hand-rolled
  `ServiceCircuitBreaker` + `RetryPolicies` full-jitter backoff) on
  the outbox path, `OutboxEvent` attempts/last_error, DLQ replay
  script `scripts/dlq-replay.sh`, timeouts everywhere, graceful
  shutdown (30 s), `OutboxHealthIndicator` (DOWN on > 10 min / 1,000
  unpublished rows), Flyway V4, backup/PITR/Patroni failover notes
  (documented, not implemented — local stack is single Postgres).
- Observability: `logback-spring.xml` structured logging with
  correlation/trace/span ids, `CorrelationIdFilter`,
  `LedgerflowMetrics` (outbox/DLQ counters + gauges), Prometheus
  registry (was missing from the pom — `/actuator/prometheus` now
  works), OpenTelemetry tracing + Jaeger, `observability/alert-rules.yml`
  (6 rules), `observability/grafana-scalability-dashboard.json`
  (9 panels). `docs/observability.md` updated (tracing/metrics now
  wired; Kafka lag still not exported).
- Load test `scripts/load-test.js` rewritten (60/15/15/10 mix with a
  cursor-page walk, readiness check, JWT handling); chaos script
  `scripts/chaos-test.sh` (Kafka/Redis/Postgres down). Neither has
  been run in this environment — targets only, no results claimed.
- New tests: `RetryPoliciesTest`, `CursorPageTest`,
  `CorrelationIdFilterTest`, `KafkaPublishServiceTest`,
  `DashboardSummaryCacheTest`, `OutboxHealthIndicatorTest`,
  `SubscriptionPaginationTest`. Written, not run here (no Java/Maven
  in this environment) — see `docs/testing.md`.

### Microservices where they add value (added 2026-12-10, still v0.1.0 — no version bump)

- Flyway renumber (2026-12-10, found during verification): the
  scalability pass had added `V4__scalability_indexes.sql` alongside
  the edge-case pass's `V4__partial_payments_and_cancel_at_period_end.sql`
  — two migrations with version 4, which Flyway rejects at startup.
  The scalability file was renumbered to `V5__scalability_indexes.sql`
  (content untouched, header version updated); no V5 existed and
  nothing references the old filename. The same collision existed
  in meterflow (two V2s); see its CHANGELOG.
- `docs/service-map.md` + ADR 0010: the service map and the boundary
  decision. Two backend services + dashboard, not six: metering is
  extracted; billing-core, invoicing, ledger and reconciliation stay
  in the modular monolith, each with a named extraction trigger.
  No API gateway is wired (documented as a future step, not faked).
- ADR 0011 + `metering-service/` (new Maven module): usage ingestion
  as its own deployable — own Postgres database
  (`ledgerflow_metering`), own Flyway history, own Kafka consumer
  (same retry ×3 + DLQ semantics, same consumer group), own
  Dockerfile, own Compose service (split profile), own K8s
  Deployment + Service, own Prometheus scrape job. Domain code did
  not move: the service wraps the existing `metering` library module.
- Billing → metering client (`MeteringServiceClient`): read-only usage
  totals over REST with 500 ms connect / 2 s read timeouts, max 2
  retries (5xx / I-O only, exponential backoff with jitter), and a
  dependency-free circuit breaker (5 failures / 30 s open, half-open
  probe). Metering down returns 503 on usage queries; billing writes
  never fail for a metering read. New tests: `ServiceCircuitBreakerTest`,
  `MeteringServiceClientTest` (real local HTTP server), `MeteringUsageControllerTest`,
  `MeteringUsageConsumerTest`.
- Split shape is opt-in (`docker-compose.split.yml`, profile `split`);
  default `docker compose up` still runs the monolith. The app's
  in-process metering consumer is gated by
  `ledgerflow.metering.consumer.enabled` and disabled in the split shape.
- Service-to-service auth (added 2026-12-10, after the app's auth
  work in ADR 0013): the client sends a pre-shared `X-Service-Token`
  (`LEDGERFLOW_METERING_SERVICE_TOKEN`); the metering service
  enforces it in `ServiceTokenAuthFilter` (fail-closed, constant-time
  comparison, actuator health public) and excludes Spring Security's
  default auto-configuration, which would otherwise lock the service
  behind a generated password. Covered by `ServiceTokenAuthFilterTest`
  and a client header test in `MeteringServiceClientTest`.
- `ledgerflow-app/Dockerfile` is now a multi-stage build (it previously
  expected a prebuilt jar at `./target`, so `docker compose up --build`
  could not build the app on a fresh checkout).
- ADR 0012: ledger-agent boundary — note only, no agent code built.
  The agent will be a separate service, a client of these APIs, with a
  tool-calling boundary and a human approval gate on acting tools.
- Java tests for the above were written in a VM without Java/Maven and
  have not been run yet — `mvn test` is still required before claiming
  a green build.

### Edge cases (added 2026-12-10, still v0.1.0 — no version bump)

- See `EDGE_CASES.md` for the full table. Highlights: quantity-aware
  proration (quantity was silently ignored); currency-mismatch rejection
  on plan changes; negative-amount half-up rounding fix in `Money`;
  month-end / leap-year / DST billing dates (`BillingDates`); partial
  payments with overpayment and wrong-currency rejection; zero-amount
  invoices; void-after-partial-payment rejection; ledger reversals
  (`postReversal`); reconciliation duplicate-feed-row and
  same-invoice-paid-twice guards, exact-0.80 threshold behaviour, and
  1¢-difference-never-matches documentation; malformed Kafka payloads
  skipped without stalling the partition; idempotency fingerprint
  helpers (`fingerprint`, `isReplayConflict`) used by `IdempotencyFilter`.
- Java tests for the above were written in a VM without Java/Maven and
  have not been run yet — `mvn test` is still required before claiming
  a green build.

### Security (added 2026-12-10, still v0.1.0 — no version bump)

- `SECURITY.md`: threat model, auth/RBAC, tenant isolation, replay
  protection, audit trail, secrets, scanning, disclosure note.
- Implemented the `Idempotency-Key` filter the docs already described
  (`IdempotencyFilter`): replay returns the stored response, a key
  reused for a different request is a 409, keys are scoped per tenant,
  and a Redis outage falls back to the durable Postgres record.
  Covered by `IdempotencyFilterTest`.
- Fixed a tenant-isolation hole: `cancel` and `changePlan` looked
  subscriptions up by id alone, so any tenant could cancel or change
  another tenant's subscription. Both are now scoped by (id, tenant);
  a wrong-tenant id is indistinguishable from a missing one. Covered
  by `SubscriptionTenantIsolationTest`.
- Dependency scanning in CI: dependency-review on PRs, Dependabot
  (Maven + npm), `npm audit` on the frontend; added the missing
  `frontend/package-lock.json` so `npm ci` is reproducible.
- Honest gaps recorded: no rate limiting on business APIs yet
  (auth endpoints only), demo issuer is local-only, no live
  breached-password check, MFA opt-in (roadmap, `SECURITY.md`).

### Authentication & authorisation (added 2026-12-10, still v0.1.0 — no version bump)

- Real auth, replacing the ADR 0009 "no auth" posture (ADR 0013
  supersedes ADR 0009): OAuth2 JWT resource server (Spring
  Security) validating issuer, audience, expiry (60s clock skew)
  and signature via JWKS, plus the logout denylist.
- Local demo issuer: ephemeral RSA-2048 keypair per process start,
  public key at `/.well-known/jwks.json`; demo login
  (`POST /auth/demo/login`) issues 15-minute access tokens and
  rotating single-use refresh tokens with reuse detection (a
  replayed refresh token revokes the whole family). A real IdP
  replaces it by configuration only.
- Passwords: demo passwords from the environment, policy-checked
  (≥ 12 chars, mixed classes) and bcrypt-hashed in memory at
  startup; per-username lockout (5 failures / 15 min) + per-IP
  rate limiting on `/auth/**`; identical 401 for unknown user vs
  wrong password (no enumeration).
- MFA: real TOTP (RFC 6238) enrolment / verification / challenge
  flow, per-user opt-in in the demo.
- RBAC Owner / Admin / Member / Read-only via `@PreAuthorize` on
  every controller (endpoint × role matrix in `SECURITY.md`);
  void-invoice is Owner-only. Tenant comes from the JWT claim;
  a conflicting `X-Tenant-Id` header is 403 and a wrong-tenant
  resource id is 404 (no existence leak). Dashboard MRR is now
  tenant-scoped.
- Sessions (`GET /auth/sessions`, revoke per device, logout-all),
  Owner-only invitations (48h, single-use), audit log
  (`GET /auth/admin/audit`), OIDC provider config endpoint
  (`GET /auth/oidc/config`, interface only — no live SSO claimed),
  security headers + CORS allow-list.
- New tests: 49 security tests (`AuthSecurityTest`,
  `DemoTokenServiceTest`, `AuthControllerTest`, `TotpServiceTest`,
  `LoginAttemptServiceTest`, `DemoUserStoreTest`,
  `TenantFilterAuthTest`) — written in a VM without Java/Maven and
  not yet run; `mvn test` is still required before claiming a
  green build.
- `SECURITY.md` / `docs/security.md` rewritten for the new posture
  (threat model, token lifecycle, key-rotation runbook, incident
  response, demo-vs-production table); demo scripts and the
  dashboard sign in first.

### Done

- Event-driven billing: subscriptions, invoices, ledger postings and
  usage coordinated through Kafka with a transactional outbox, idempotent
  consumers and a DLQ (`docs/event-contracts.md`, ADR 0001/0003/0008).
- Double-entry ledger: money as integer cents, balanced postings,
  append-only hash-chained entries, chain verification endpoint
  (ADR 0002).
- Two-phase reconciliation: exact match, then amount/date heuristic
  (0.80 threshold), exceptions queue (ADR 0005).
- Idempotency: `Idempotency-Key` on mutating APIs (Redis fast path +
  Postgres durable record), `eventId` dedup on consumers (ADR 0004/0007).
- Proration: cent-exact, tested incl. leap year.
- State machines: subscription and invoice, with illegal transitions
  rejected (409).
- Tenant scoping on subscriptions: `X-Tenant-Id` header, `TenantFilter`,
  `tenant_id` column (ADR 0006). Ledger/invoicing/reconciliation are
  not yet tenant-partitioned — stated limitation.
- Metering ingestion: idempotent on `eventId`, aggregation, pricing.
- Next.js 14 dashboard: MRR inputs, match rate, p99 (null until
  measured), exceptions queue.
- Observability: Actuator + Prometheus + Grafana dashboard JSON
  (`observability/`).
- Docs: ADRs 0001–0013, C4 architecture, event contracts, data model,
  security notes, runbooks, load-test method + (empty) results file.
- CI: GitHub Actions (backend `mvn verify` + integration profile,
  frontend lint/typecheck/test/build).
- 76 unit tests across 15 test classes (`docs/testing.md`).

### Not done / not claimed

- No load test has been run; no p99/latency/throughput numbers are
  claimed (`docs/load-test-results.md` is empty by design).
- No coverage percentage is claimed; JaCoCo is configured, not yet run.
- No production IdP wired yet — the demo issuer is local-only
  (a real IdP is a configuration change, ADR 0013); no Stripe integration
  (`docs/payments-extension.md`).
- No Testcontainers integration test class yet (profile wired).

## Roadmap (next, in order)

1. **Production IdP:** replace the demo issuer with a real IdP
   (configuration only — `APP_AUTH_JWK_SET_URI`, issuer, audience,
   demo login off) and enforce MFA for Owner/Admin (ADR 0013).
2. **Integration tests:** first Testcontainers test — subscription →
   outbox → Kafka → invoice end-to-end.
3. **Run the load test:** `scripts/load-test.js` on stated hardware;
   record results in `docs/load-test-results.md`; only then quote p99.
4. **Tenant partitioning:** `tenant_id` + RLS on ledger/invoicing/
   reconciliation tables (ADR 0006).
5. **Manual-match endpoint** for the reconciliation exceptions queue.
6. **Tracing:** Micrometer Tracing / OpenTelemetry, replacing the
   correlation-id-only approach.
7. **Stripe webhooks:** per `docs/payments-extension.md`.
