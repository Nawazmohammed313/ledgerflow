> Copyright (c) 2026 Mohammed Nawaz. All rights reserved. No part of this repository may be copied, reproduced, distributed, or used without written permission. This is not open-source software.
>
> **Do not copy.** This is Mohammed Nawaz's personal portfolio project. The code is shown so reviewers can read it; it is not licensed for reuse. Do not copy, reproduce, distribute, or use any part of it without his written permission.
>
> Domain inspiration only: the billing domain model of systems such as Kill Bill. This is not a fork, contains no copied code from Kill Bill or any other repository, and crediting that idea does not grant anyone a licence to copy this code.

# LedgerFlow

[![CI](https://img.shields.io/badge/CI-pending%20first%20push-lightgrey)](.github/workflows/ci.yml)
[![Java 21](https://img.shields.io/badge/Java-21-ED8B00)](pom.xml)
[![Spring Boot 3](https://img.shields.io/badge/Spring%20Boot-3.3-6DB33F)](pom.xml)
[![License: Proprietary](https://img.shields.io/badge/License-Proprietary%20%E2%80%94%20All%20Rights%20Reserved-red)](LICENSE)
[![Status](https://img.shields.io/badge/Status-v0.1.0--SNAPSHOT-lightgrey)](CHANGELOG.md)

> **CI status:** the workflow in [`.github/workflows/ci.yml`](.github/workflows/ci.yml) has not run yet — this repository has not been pushed to GitHub. The badge above is a placeholder, not a passing build; it becomes a live status badge on the first push.

**Senior-level summary: an original, event-driven subscription billing
and payment reconciliation platform (Java 21, Spring Boot 3, Kafka,
PostgreSQL, Redis, Next.js 14) that solves the hard billing problem —
never losing a cent across retries, crashes, and bank feeds — with a
transactional outbox, idempotent consumers, a hash-chained double-entry
ledger, and two-phase reconciliation.**

LedgerFlow is a portfolio project, written from scratch. It is inspired
by the *domain model* of open-source billing systems such as Kill Bill
(subscriptions, invoices, payments) — **it is not a fork, contains no
copied code from Kill Bill, OpenMeter, Lago, or any other repository,
and is not affiliated with any of them.** All demo data is synthetic.

> **New here?** Start with [`REVIEW.md`](REVIEW.md) (30-second review:
> the first 3 files to open, what to probe, 3 talking points)
> or jump straight to the [2-minute walkthrough](#2-minute-walkthrough).

> **Deployment — local-only for now.** Run with `docker compose up`
> (see [How to run](#how-to-run)); Kubernetes manifests in [`k8s/`](k8s/)
> define the services for a local cluster. There is **no live cloud
> deployment and no live demo URL** — no Render / Fly.io / Railway /
> AWS EKS deploy step, no container-registry push, and no domain.

## Why this matters

Billing is where "eventually consistent" meets "never lose a cent". A
subscription change must produce an invoice, a balanced ledger posting,
and — days later — a match against a bank transaction, without
double-charging on a retry, without losing an event on a crash, and
with an audit trail that can prove what happened. LedgerFlow builds
that pipeline and, unusually for a portfolio project, labels its own
limits honestly: no benchmark has been run yet (p99 is `null`, not an
invented number), auth is real but behind a local demo issuer (not a
production IdP), and tenant isolation is partial (subscriptions +
dashboard MRR only). Each limit has an ADR and a roadmap item — see
[`CHANGELOG.md`](CHANGELOG.md).

## Architecture

```
                         ┌─────────────────────┐
                         │  Next.js Dashboard  │  MRR · match rate
                         │  (frontend/)        │  p99 · exceptions
                         └──────────┬──────────┘
                                    │ REST
                         ┌──────────▼──────────┐
                         │  ledgerflow-app     │  REST controllers
                         │  (Spring Boot)      │  OAuth2 JWT + RBAC
                         │                     │  Idempotency-Key filter
                         └──────┬──────┬───────┘
              ┌─────────────────┘      └─────────────────┐
              ▼                                          ▼
   ┌──────────────────┐   outbox    ┌─────────────────────────┐
   │  billing-core    │ ──────────► │  Kafka                  │
   │  subscriptions,  │  (tx)       │  billing.events         │
   │  catalogue,      │             │  ledger.postings        │
   │  pricing,        │             │  metering.usage (DLQ)   │
   │  proration       │             └──────┬──────────────────┘
            │                              │ idempotent consumers
            │                              ▼
   ┌────────▼─────────┐   ┌──────────────┐  ┌──────────────────┐
   │  invoicing       │   │  ledger      │  │  reconciliation  │
   │  invoices,       │   │  double-     │  │  two-phase match │
   │  state machine   │   │  entry, hash │  │  exceptions queue│
   └────────┬─────────┘   │  -chained    │  └────────┬─────────┘
            │             └──────┬───────┘           │
            │  ┌────────────────▼──┐                │
            └─►│  metering         │◄───────────────┘
               │  usage ingestion  │
               └───────────────────┘
   ┌──────────────────────────────────────────────────────────┐
   │  PostgreSQL (billing, ledger, outbox) · Redis (idem.)    │
   │  Prometheus + Grafana (observability/)                   │
   └──────────────────────────────────────────────────────────┘
```

Full C4-style architecture (context, containers, components, state
machines, invariants): [`docs/architecture.md`](docs/architecture.md).
Event contracts: [`docs/event-contracts.md`](docs/event-contracts.md).
Data model: [`docs/data-model.md`](docs/data-model.md). Decisions:
[`docs/adr/`](docs/adr/) (18 ADRs, each with rejected alternatives).
Service map (which modules are services, which stay in the app, and
why): [`docs/service-map.md`](docs/service-map.md) — microservices
where they add value, not microservices everywhere (ADR 0010).
What is modelled on which real system, with the exact source posts:
[`docs/real-world-model.md`](docs/real-world-model.md).

## How this maps to Airbnb Orpheus and Stripe Billing

The payment and billing architecture is **modelled on** two published architectures —
Airbnb's Orpheus and Stripe Billing — from their engineering posts and docs. All code is
original, written for this project; nothing was copied from Airbnb or Stripe (both
closed-source), and there is no affiliation. The full source list, what was taken, and
what was deliberately *not* copied is in
[`docs/real-world-model.md`](docs/real-world-model.md).

| Published pattern | Where it lives here |
|---|---|
| **Orpheus: Pre-RPC → RPC → Post-RPC** — reserve the idempotency key in a DB transaction, call the PSP with no DB access, persist the result in a DB transaction; no network in Pre/Post-RPC, no DB in RPC | `payments/…/OrpheusPaymentExecutor.java` (ADR 0015); every charge goes through it |
| **Orpheus: idempotency tables on the sharded master, never a replica**; status query before re-charge on retry | `ledgerflow-app/…/idempotency/ShardedIdempotencyMaster.java` (ADR 0017); 16 shards on the single Postgres master today |
| **Orpheus/Stripe: retryable vs non-retryable classification** — misclassification is a correctness bug | `payments/…/PaymentFailureClassifier.java`; hard declines (lost/stolen card, incorrect number, …) are never retried |
| **Stripe Billing: Product → Price → Subscription → Invoice → PaymentIntent** | `billing-core/…/Product.java`, `Price.java`, `Subscription.java` (ADR 0016); a price change is a new Price row, never an edit |
| **Stripe Billing: subscription lifecycle** — `incomplete` / `incomplete_expired`, `past_due`, `unpaid`, `paused` | `billing-core/…/SubscriptionStatus.java` |
| **Stripe Smart Retries: up to 8 retries within 2 weeks, no retry on hard declines** | `billing-core/…/DunningPolicy.java` — fixed schedule (1 h, 6 h, 1 d, 2 d, 3 d, 5 d, 7 d, 10 d); Stripe's ML-chosen times are *not* reproduced |
| **Stripe PaymentIntents: no terminal `failed`** — a failed attempt returns to `requires_payment_method` | `payments/…/PaymentIntentStatus.java` |
| **Stripe webhooks: verify HMAC on the raw body, dedupe on `event.id`, fulfil off the critical path** | `POST /api/v1/webhooks/stripe` (ADR 0018); 503 until a real signing secret is configured |

Honest limits, stated plainly: the wired PSP is a **simulated provider** (deterministic,
in-memory, no network, no real money) — it proves the *structure*, not a real Stripe
integration. Dunning decisions are stored (`next_retry_at`) but **no scheduler runs them
yet**; the `INCOMPLETE` 23-hour expiry and the renewal job do not exist yet. All 16
idempotency shards live on one Postgres. No load test has been run, and no latency or
throughput numbers are claimed for any of this (see [Performance](#performance)).

## The dashboard (what you see)

```
┌─ LedgerFlow — Billing overview ─────────────────────────────┐
│ Synthetic demo data only. Latency: not measured yet         │
│ (target p99: 300 ms).                                       │
│                                                             │
│  Active subscriptions    MRR        Open invoices           │
│  3                       $219.95    0                       │
│                                                             │
│  Reconciliation match rate    p99 latency                   │
│  50.0%                        Not measured                  │
│                                                             │
│  ⚠ 1 transaction needs review in the exceptions queue.      │
└─────────────────────────────────────────────────────────────┘
```

The values above are the dashboard after the walkthrough below
(seed data + one reconciliation run). The real UI is the Next.js app
in `frontend/` — `/` (overview with status charts), `/subscriptions`
(search + status filter), `/invoices` (open balance + chart), `/reconciliation`
(live match rate + run control), `/exceptions`, and `/ledger` (hash-chain
verification + account balances). Every page fetches from the Java API
with loading / error / empty states; charts are client-side SVG from API
aggregates. Run it with `cd frontend && npm install && npm run dev`
(http://localhost:3000) or `docker compose --profile ui up -d dashboard`
(http://localhost:3002). Sign in first at `/login` (demo users are
listed in `SECURITY.md`); the banner shows the signed-in user, tenant
and roles, write actions are hidden for roles that cannot do them, and
expired sessions redirect to sign-in. See `frontend/README.md` and
`SECURITY.md`.
No screenshot of a running product is bundled because no long run has
been executed yet — see [`docs/observability.md`](docs/observability.md);
the Grafana dashboard JSON is in `observability/grafana-dashboard.json`.
The dashboard *design* is available as a Figma export — see
[Design](#design) below.

## Design

The dashboard design lives in Figma. The primary reference is the
**Creative Edition**:

[Portfolio Dashboards — Creative Edition](https://www.figma.com/design/FBEvMPzevFP2onNqQLT1qz)
(fileKey `FBEvMPzevFP2onNqQLT1qz`).

An export of the ledgerflow Creative Edition frames is committed in
[`docs/designs/figma-creative-ledgerflow.png`](docs/designs/figma-creative-ledgerflow.png)
— the dark premium dashboard: gradient hero, KPI cards, a 7-day
revenue bar chart, a reconciliation donut, and a live-activity strip.
The React UI in `frontend/` follows this styling (dark premium theme,
gradient hero, KPI cards, charts) without claiming pixel-perfect
parity with the Figma frames. See
[`docs/designs/README.md`](docs/designs/README.md) for what it shows.

![ledgerflow dashboard design — Creative Edition Figma export](docs/designs/figma-creative-ledgerflow.png)

The earlier edition is also kept: [Portfolio Dashboards —
ledgerflow, meterflow, centledger](https://www.figma.com/design/WVL3tofXfwrW1su0IsWdMS)
(fileKey `WVL3tofXfwrW1su0IsWdMS`), exported in
[`docs/designs/figma-design-system-ledgerflow.png`](docs/designs/figma-design-system-ledgerflow.png)
— the shared design system (colours, Inter type scale, responsive
rules) plus the Overview dashboard as desktop and mobile frames.

These are Figma design exports, not screenshots of the running product:
the values in the frames are synthetic demo data, and the live UI is
the Next.js app in `frontend/` described above.

## 2-minute walkthrough

One command starts everything (Postgres, Kafka, Redis, the app,
Prometheus, Grafana):

```bash
docker compose up -d
```

Then seed the synthetic demo data and run the demo requests:

```bash
psql "postgresql://ledgerflow:ledgerflow@localhost:5432/ledgerflow" \
  -f scripts/seed-demo-data.sql
bash scripts/demo-curls.sh
```

What happens, in order:

1. **Create a subscription** — `POST /api/v1/subscriptions` with
   `Idempotency-Key: demo-sub-001` and `X-Tenant-Id: demo-tenant`.
   Repeat the call with the same key: you get the stored response
   back, and no second subscription is created.
2. **Post a balanced ledger entry** — debit Accounts Receivable
   4999¢, credit Subscription Revenue 4999¢. Try an unbalanced
   posting: HTTP 422, nothing written.
3. **Ingest a usage event** — then ingest it again: the duplicate is
   ignored (`eventId` is the primary key).
4. **Run reconciliation** — `POST /api/v1/reconciliation/run?date=2026-12-01`:
   the bank transaction for `inv_demo_001` matches exactly; the
   unknown-reference transaction lands in the exceptions queue.
5. **Open the dashboard** — <http://localhost:3000> — sign in at
   `/login` as `demo-owner` (`Demo-Owner-2026!`, local demo only) —
   and the exceptions page at <http://localhost:3000/exceptions>.
6. **Try it in Swagger UI** — open
   <http://localhost:8080/swagger-ui.html>, click **Authorize** and
   paste the access token from `POST /auth/demo/login` (as
   `demo-owner`), then try `GET /api/v1/dashboard/summary` — the same
   result as `demo-curls.sh`, with the request/response shapes
   documented next to it.

Sample output — `GET /api/v1/dashboard/summary` after the walkthrough:

```json
{
  "activeSubscriptions": 3,
  "mrrCents": 21995,
  "openInvoices": 0,
  "exceptionCount": 1,
  "matchRate": 0.5,
  "p99LatencyMs": null
}
```

(`mrrCents` 21995 = 11997¢ from the seed data — PRO 4999¢ × 2 +
STARTER 1999¢ × 1 — plus 9998¢ for the PRO × 2 subscription created
by `demo-curls.sh`. `p99LatencyMs` is `null` because no benchmark has
been run — see [Performance](#performance).)

## What it demonstrates

| Feature | Senior skill it shows | Where to verify |
|---|---|---|
| Event-driven design (Kafka, outbox, DLQ) | Designing for failure: at-least-once delivery, idempotent consumers, poison-event handling | `ledgerflow-app/…/outbox/OutboxPublisher.java`, `…/kafka/MeteringEventConsumer.java`, ADR 0001/0003/0008 |
| Idempotency | Retries that cannot double-charge, at API, consumer and ingestion layers | `ledgerflow-app/…/idempotency/IdempotencyService.java`, ADR 0004/0007 |
| Double-entry ledger | Money correctness: integer cents, balanced postings, append-only hash-chained audit trail | `ledger/src/main/java/com/ledgerflow/ledger/LedgerService.java`, ADR 0002 |
| Reconciliation | Two-phase matching with a confidence threshold and an exceptions queue — never silently mis-posting | `reconciliation/…/ReconciliationService.java`, ADR 0005 |
| Multi-tenancy | Tenant-scoped subscriptions (tenant from the JWT claim, header must match, tested) — with the partial boundary stated, not hidden | `ledgerflow-app/…/web/TenantFilter.java`, ADR 0006 |
| Authentication & authorisation | OAuth2 JWT resource server (issuer/audience/expiry/signature via JWKS, 60s skew), 15-min access + rotating refresh tokens with reuse detection, bcrypt demo login with lockout, TOTP MFA, RBAC Owner/Admin/Member/Read-only, audit log | `ledgerflow-app/…/security/`, `SECURITY.md`, ADR 0013 |
| Observability | Actuator + Prometheus + Grafana, runbooks for DLQ / outbox lag / hash-chain failure | `observability/`, `docs/runbooks.md`, `docs/observability.md` |
| State machines + proration | Explicit transitions (409 on illegal moves), cent-exact proration incl. leap year | `billing-core/…/ProrationService.java`, `…/SubscriptionStatus.java` |
| Orpheus payment execution | Pre-RPC / RPC / Post-RPC around every PSP call, status query before re-charge, bounded retries | `payments/…/OrpheusPaymentExecutor.java`, ADR 0015 |
| Stripe Billing model | Product → Price → Subscription, full lifecycle incl. `past_due` / `unpaid` / `paused`, Smart-Retries-style dunning, proration behaviour | `billing-core/…/Product.java`, `…/Price.java`, `…/DunningPolicy.java`, ADR 0016 |
| Sharded idempotency master | Shard-keyed Postgres records, IN_PROGRESS/COMPLETED lifecycle, replay on duplicate | `ledgerflow-app/…/idempotency/ShardedIdempotencyMaster.java`, ADR 0017 |
| Stripe webhooks | HMAC on raw body, dedupe on `event.id`, idempotent fulfilment | `ledgerflow-app/…/web/StripeWebhookController.java`, ADR 0018 |

## How to run

Prerequisites: Docker + Docker Compose, Java 21, Maven 3.9+, Node 20+.

```bash
cp .env.example .env         # local config — every secret / environment-specific
                             # value comes from here; .env is git-ignored.
                             # Defaults work out of the box for a local demo.
docker compose up -d          # Postgres, Kafka, Redis, app, Prometheus, Grafana
./mvnw clean verify            # unit tests (JaCoCo report in target/site/jacoco/)
java -jar ledgerflow-app/target/ledgerflow-app-0.1.0-SNAPSHOT.jar
cd frontend && npm install && npm run dev   # http://localhost:3000
```

- API: <http://localhost:8080> · health: <http://localhost:8080/actuator/health>

### Configuration (`.env`)

All secrets and environment-specific config come from environment
variables, documented with safe demo defaults in [`.env.example`](.env.example):
database URL / user / password (`SPRING_DATASOURCE_*`, `POSTGRES_*`),
Kafka bootstrap servers (`SPRING_KAFKA_BOOTSTRAP_SERVERS`), Redis host
(`SPRING_DATA_REDIS_HOST`), Grafana admin password
(`GF_SECURITY_ADMIN_PASSWORD`), demo-user passwords
(`DEMO_PASSWORD_DEMO_*`, local demo only), and the real-IdP settings
(`APP_AUTH_JWK_SET_URI`, `APP_AUTH_OIDC_*` — leave blank for the demo
issuer). The split shape adds `POSTGRES_METERING_*` for the
metering-service database. The dashboard takes its API base URL from
`frontend/.env.local` (copy `frontend/.env.local.example`).

```bash
./mvnw test                    # unit tests (no infra needed)
./mvnw verify -Pintegration    # Testcontainers integration profile (Postgres + Kafka)
./mvnw package -DskipTests     # build the runnable jar without running tests
./mvnw -pl ledgerflow-app -am clean verify   # build / test one module + its dependencies
```

### Split shape (metering as its own service)

```bash
docker compose -f docker-compose.yml -f docker-compose.split.yml --profile split up -d --build
```

Runs `metering-service` (port 8081) on its own database
(`ledgerflow_metering`) with its own Kafka consumer; the app's
in-process metering consumer is disabled and usage queries go to the
service through a timeout/retry/circuit-breaker client. Default
`docker compose up` still runs the modular monolith. Details:
[`docs/service-map.md`](docs/service-map.md), ADR 0010, ADR 0011.
Kubernetes manifests for both services: [`k8s/`](k8s/) — local-only
for now: `docker compose` is the one-command local demo path, `k8s/`
is the production-ready Kubernetes definition for a local cluster,
and there is no live cloud deployment.
- Prometheus: <http://localhost:9090> · Grafana: <http://localhost:3001>
  (local demo login `admin` / `admin` — the default from `.env.example`;
  change `GF_SECURITY_ADMIN_PASSWORD` in `.env` for any shared use;
  see [`SECURITY.md`](SECURITY.md))

## Demo / API examples

Every API call needs a Bearer token. Sign in first as the demo
owner (password `Demo-Owner-2026!` — local demo only, see
`SECURITY.md` for the other demo users), then pass the token:

```bash
# Sign in (demo issuer) — returns accessToken (15 min) + refreshToken
TOKEN=$(curl -s -X POST http://localhost:8080/auth/demo/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"demo-owner","password":"Demo-Owner-2026!"}' \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["accessToken"])')

# Create a subscription (idempotent — repeat with the same key, no duplicate)
curl -X POST http://localhost:8080/api/v1/subscriptions \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: demo-sub-001' -H 'X-Tenant-Id: demo-tenant' \
  -d '{"customerId":"cust_demo_001","planCode":"PRO_MONTHLY","quantity":2}'

# List subscriptions (tenant-scoped — the tenant comes from the token claim)
curl http://localhost:8080/api/v1/subscriptions -H "Authorization: Bearer $TOKEN"

# Post a ledger entry (balanced double-entry, money in cents)
curl -X POST http://localhost:8080/api/v1/ledger/postings \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-post-001' \
  -d '{"reference":"inv_demo_001","lines":[
        {"account":"ACCOUNTS_RECEIVABLE","debitCents":4999,"creditCents":0},
        {"account":"SUBSCRIPTION_REVENUE","debitCents":0,"creditCents":4999}]}'

# Charge an invoice through the Orpheus executor (simulated PSP — no real money).
# Repeat with the same Idempotency-Key: the stored result is replayed, no second charge.
# Scenarios: success (default), insufficient_funds, lost_card, requires_action, timeout.
curl -X POST http://localhost:8080/api/v1/invoices/inv_demo_001/charge \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: demo-charge-001' \
  -d '{"scenario":"success"}'

# Ingest a usage event (duplicate eventId is ignored)
curl -X POST http://localhost:8080/api/v1/metering/events \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"eventId":"evt_demo_001","subscriptionId":"sub_demo_001","metric":"api_calls","quantity":1500}'

# Run reconciliation for a date
curl -X POST "http://localhost:8080/api/v1/reconciliation/run?date=2026-12-01" \
  -H "Authorization: Bearer $TOKEN"

# Dashboard aggregates (MRR, match rate, p99 — null until measured)
curl http://localhost:8080/api/v1/dashboard/summary -H "Authorization: Bearer $TOKEN"

# Verify the ledger hash chain
curl http://localhost:8080/api/v1/ledger/verify-chain -H "Authorization: Bearer $TOKEN"
```

Full script: [`scripts/demo-curls.sh`](scripts/demo-curls.sh) (signs in
first, then runs the same calls; no token needed from you).

## API docs (OpenAPI / Swagger UI)

Every endpoint is documented in the OpenAPI 3 spec at
[`docs/openapi.yaml`](docs/openapi.yaml) — 36 operations across
Subscriptions, Invoices, Ledger, Reconciliation, Metering, Dashboard
and the demo auth provider. The spec is hand-maintained and verified
against the code by `scripts/check-openapi.py` (run in CI); the live
spec served by the app is authoritative at runtime.

- Swagger UI: <http://localhost:8080/swagger-ui.html>
- Machine-readable spec: <http://localhost:8080/v3/api-docs>

Sign in first (`POST /auth/demo/login` as `demo-owner`), then click
**Authorize** in Swagger UI and paste the access token as a Bearer
token — every `/api/v1/**` endpoint takes
`Authorization: Bearer …`, `X-Tenant-Id` must match the token's
tenant, and mutating calls accept an `Idempotency-Key` header
(replay the same key + body for the stored response; same key +
different body → 409).

The queued `ledger-agent` service (not built yet) will follow the
same convention: springdoc-openapi, Swagger UI at `/swagger-ui.html`
and the live spec at `/v3/api-docs`.

## Tests

```bash
./mvnw test                    # 227 test methods, 38 classes (counted 2026-12-10; not run in this VM — no JVM)
./mvnw verify -Pintegration    # Testcontainers integration profile (Postgres + Kafka)
cd frontend && npm test        # Vitest — 6 tests, 2 files (measured 2026-12-10)
```

What the tests prove — see [`docs/testing.md`](docs/testing.md) for
the full table: proration to the cent (incl. leap year), subscription
and invoice state machines, double-entry balance + hash-chain tamper
detection, exact/heuristic reconciliation, idempotency replay, tenant
filtering, and the security suite (401/403/404 matrix, token
validation, refresh rotation + replay revocation, lockout, TOTP
vectors — `ledgerflow-app/src/test/java/com/ledgerflow/app/security/`). JaCoCo is configured in the parent `pom.xml`; **no coverage
percentage is claimed** — the suite has not been executed in the
environment where this repo was assembled (no JVM available there),
so run it and record the number before quoting it.

API contract and data model: [`docs/openapi.yaml`](docs/openapi.yaml)
(live spec at `/v3/api-docs`, UI at `/swagger-ui.html`) and
[`docs/data-model.md`](docs/data-model.md). One-command workflow:
[`Makefile`](Makefile) (`make up`, `make test`, `make lint`,
`make demo`). The quality gates (format, coverage, static analysis)
are listed in [`CONTRIBUTING.md`](CONTRIBUTING.md).

## Static analysis (SonarQube / SonarCloud)

SonarQube / SonarCloud is configured (see [`docs/SONAR.md`](docs/SONAR.md)); the quality-gate badge will be added once the first scan passes green.

Static analysis runs on every PR (the `sonar` CI job): build + tests +
JaCoCo coverage first, then one repo-wide SonarCloud scan (Java +
TypeScript), and the job fails
when the quality gate is red (once the `SONAR_TOKEN` secret is set; until then the job skips gracefully — see [`docs/SONAR.md`](docs/SONAR.md)). The gate is the Sonar default ("Sonar
way"): no new bugs, no new vulnerabilities, no new security hotspots
left unreviewed, no new code smells above the default threshold, and
coverage on new code. It is not weakened anywhere. No scan has run yet, so no quality-gate badge is shown — see
[`docs/SONAR.md`](docs/SONAR.md) for the 2-minute setup, local runs,
and what was fixed / reviewed in the first pass.

```bash
# Local SonarQube (Docker Compose profile "sonar", dashboard http://localhost:9000):
scripts/sonar-local.sh
# Java-only scan by hand (needs SONAR_TOKEN in .env):
./mvnw verify sonar:sonar -Dsonar.host.url=http://localhost:9000 -Dsonar.token="$SONAR_TOKEN"
```

## Performance

**No load test has been run yet, and no latency or throughput numbers
are claimed.** The method is ready and reproducible:

- Script: [`scripts/load-test.js`](scripts/load-test.js) (k6, 50 VUs
  sustained, 7 minutes: 60% metering ingest, 15% subscription reads,
  15% subscription cursor-page walk, 10% dashboard summary).
- Method + targets: [`docs/load-testing.md`](docs/load-testing.md)
  (targets, not results: p99 < 300 ms, error rate < 1%).
- Scalability, reliability, failure modes, alerts, chaos tests:
  [`docs/scalability.md`](docs/scalability.md),
  [`docs/reliability.md`](docs/reliability.md),
  [`docs/failure-modes.md`](docs/failure-modes.md),
  [`docs/alerts.md`](docs/alerts.md),
  [`docs/chaos-tests.md`](docs/chaos-tests.md) — decisions in
  [ADR-0014](docs/adr/0014-scalability-reliability-observability.md).
- Results: [`docs/load-test-results.md`](docs/load-test-results.md)
  — an empty table waiting for the first real run, with a place to
  record hardware, commit, and k6 version next to the numbers.

Design scenario for the test (not a measured figure): 2.3M usage
events/day (~27/sec sustained, ~150/sec peak) on the metering path.

## Reviewing this project

See [`REVIEW.md`](REVIEW.md): the first 3 files to open, what problem
it solves, what design decisions to probe, and 3 talking points.
The short version — open these first:

1. `ledger/src/main/java/com/ledgerflow/ledger/LedgerService.java`
2. `reconciliation/src/main/java/com/ledgerflow/reconciliation/ReconciliationService.java`
3. `ledgerflow-app/src/main/java/com/ledgerflow/app/outbox/OutboxPublisher.java`

## Security notes

v0.1.1 has real authentication and authorisation behind a local
demo issuer — OAuth2/JWT resource server, RBAC (Owner / Admin /
Member / Read-only), 15-minute access tokens with rotating refresh
tokens and reuse detection, bcrypt demo login with lockout, TOTP
MFA, and an audit log. The demo issuer is local-only: set
`app.auth.demo-enabled=false` and wire a real IdP before any
shared use. Tenant isolation is implemented for subscriptions
(tenant from the JWT claim, ADR 0006) — including tenant-scoped
plan changes and cancellations, and an `Idempotency-Key` filter with
replay and key-reuse protection — and secrets come from environment
variables only, never from the repo. Full threat model, endpoint ×
role matrix, token lifecycle, key-rotation runbook and incident
response, and the honest gaps: [`SECURITY.md`](SECURITY.md)
(`docs/security.md` is the same content); the implementation is
recorded in ADR 0013 (supersedes ADR 0009). Stripe webhooks are received and fulfilled
(`POST /api/v1/webhooks/stripe`, ADR 0018) with signature verification and `event.id`
dedupe — but no real Stripe account is wired: the endpoint answers 503 until
`STRIPE_WEBHOOK_SECRET` is set, and the only PSP is the simulated demo provider (see
[`docs/payments-extension.md`](docs/payments-extension.md)).

## The portfolio set

LedgerFlow is the flagship of three original projects — see
[`PORTFOLIO.md`](PORTFOLIO.md): **ledgerflow** (billing +
reconciliation, this repo), **meterflow** (real-time usage metering),
**centledger** (multi-tenant SaaS ledger with Stripe). Together they
cover event-driven billing at scale, metering, and the SaaS ledger.

## Data & provenance

- **All demo data is synthetic** (`scripts/seed-demo-data.sql`):
  invented customer ids (`cust_demo_*`), invented company names,
  round-number amounts. No real customer data, no real credentials,
  no secrets in this repo.
- Original code, written for this project. Domain inspiration only —
  see the header of this README. No client names, and no figures
  from Kill Bill, OpenMeter, Lago, or any other project are presented
  as this project's results.
- Changelog and roadmap (done vs next): [`CHANGELOG.md`](CHANGELOG.md).

## License

Copyright (c) 2026 Mohammed Nawaz. All rights reserved. Proprietary — see `LICENSE`. This is not open-source software.

## Do not copy

This is Mohammed Nawaz's personal portfolio project, shown so reviewers can read it. It is not licensed for reuse: do not copy, reproduce, distribute, or use any part of this repository without his written permission. The domain inspiration (the billing domain model of systems such as Kill Bill) is a credit for an idea, not copied code, and does not grant anyone a licence to copy this code.
