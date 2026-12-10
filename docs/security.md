# Security — ledgerflow

> Implemented in this codebase, tested in-repo. No security
> certifications are claimed (no SOC 2, no PCI-DSS), no production
> audit has been performed, and this is a portfolio project, not a
> production system. The most important sentence in this file:
> **v0.1.1 has real authentication and authorisation behind a local
> demo issuer** (see below) — it is not a production IdP, and the
> demo-only parts are labelled as such throughout.
>
> This file is the canonical security doc; `docs/security.md` is the
> same content, so the two never drift.

## Threat model

ledgerflow is a billing and reconciliation platform: money moves
through the ledger, and one tenant's subscriptions must never be
visible to another. The threats it is built against, in priority
order:

1. **Cross-tenant data leakage** — one tenant reading, changing or
   cancelling another tenant's subscriptions.
2. **Unauthenticated access** — anyone on the network calling the API.
   Mitigated: every `/api/v1/**` call needs a valid Bearer token.
3. **Token theft / replay** — a stolen access or refresh token reused.
   Mitigated: 15-minute access tokens, rotating single-use refresh
   tokens with reuse detection, logout denylisting (see below).
4. **Credential stuffing / brute force** — password guessing against
   demo login. Mitigated: bcrypt, per-username lockout (5 failures /
   15 minutes), per-IP rate limiting on `/auth/**`.
5. **Privilege escalation** — a read-only caller performing writes.
   Mitigated: RBAC on every endpoint (matrix below).
6. **Replayed / duplicated billing requests** — a retried create
   double-creating a subscription, or a key reused for a different
   operation silently returning the wrong response.
7. **Injection** — hostile strings in headers or request bodies
   reaching SQL or smuggled into another tenant's scope.
8. **Secret leakage** — a database or Kafka credential committed,
   logged or shipped in an image.
9. **Dependency vulnerabilities** — a known CVE in a library the
   service runs.

Out of scope for this codebase: DDoS defence, WAF rules, and TLS
termination — those belong to the deployment platform, and the README
says to run this behind HTTPS.

## Authentication — OAuth2/JWT resource server (implemented)

The API is a stateless OAuth2 JWT resource server
(`ledgerflow-app/.../security/SecurityConfig.java`): every
`/api/v1/**` request must carry a Bearer token;
`/actuator/health`, `/actuator/info`, `/.well-known/jwks.json` and
the demo-login/refresh endpoints are the only unauthenticated
endpoints, and anything else is denied. Sessions are disabled
(`SessionCreationPolicy.STATELESS`); there are no cookies and no
server-side session to hijack.

### Token validation

`JwtDecoder` validates, in order: signature against the JWKS
(demo key, or the real IdP's JWKS when `app.auth.jwk-set-uri` is
set), issuer (`iss` must equal `app.auth.issuer`), audience
(`aud` must contain `app.auth.audience`), expiry (60 seconds of
clock skew allowed), then the logout denylist (a token whose `jti`
was revoked at logout is rejected before any handler runs).
A token that fails any step is 401 — the same 401 whether it is
missing, expired, badly signed, for the wrong issuer/audience, or
revoked, so the response never tells an attacker which check failed.

### The demo issuer (demo-only, not a production IdP)

`DemoKeyService` generates an ephemeral RSA-2048 keypair once per
process start. It is never written to disk, never committed, never
logged, and a restart invalidates every token issued before it.
The public key is published at `/.well-known/jwks.json`. Demo
login (`POST /auth/demo/login`) issues tokens from this key; in any
shared environment set `app.auth.demo-enabled=false` and wire a
real IdP via `APP_AUTH_JWK_SET_URI` + issuer/audience — the
resource server then trusts only the IdP's JWKS.

### Token lifecycle

```
            +------------------ demo login ------------------+
            |  POST /auth/demo/login {username, password}    |
            |  bcrypt verify -> lockout check -> MFA?        |
            v                                                |
   access token (15 min, RS256)              refresh token    |
   claims: iss, aud, sub, tenant_id,         (opaque, 256-bit,|
   roles, subjects, jti, iat, exp            SHA-256 stored,  |
            |                                 7 days, family)|
            v                                 |              |
   API calls: Bearer <access>  -- 401 if expired/revoked      |
            |                                 |              |
            +-- POST /auth/demo/refresh ------+               |
            |   rotates: old refresh dies, new pair issued   |
            |   replay of old refresh -> whole family revoked |
            v                                 |              |
   POST /auth/logout: access jti denylisted (until expiry),   |
   refresh token revoked. POST /auth/logout-all revokes all   |
   sessions for the user. GET /auth/sessions lists them;      |
   DELETE /auth/sessions/{familyId} revokes one device.       |
```

### Passwords (demo login)

- Passwords are never stored or logged in plaintext. Demo
  passwords come from environment variables (one per user, e.g.
  `DEMO_PASSWORD_DEMO_OWNER`), are checked against the password
  policy at startup (≥ 12 chars, upper, lower, digit, symbol —
  `PasswordPolicy`), and are bcrypt-hashed in memory
  (`BCryptPasswordEncoder`, cost 10) by `DemoUserStore`. The
  plaintext is discarded after hashing.
- A login request cannot self-assert a tenant or a role: both come
  from the user record. A wrong password and an unknown username
  produce the identical 401, so login cannot enumerate users.
- **Lockout:** 5 failed attempts for a username lock it for 15
  minutes (`LoginAttemptService`); a success clears the count.
  Further attempts while locked are 423.
- **Breached-password check:** not implemented live — the demo
  performs no Have I Been Pwned lookup (no network dependency, no
  password material leaving the process). The interface
  (`PasswordPolicy.BreachedPasswordChecker`) is in place and the
  no-op is labelled demo-only; production must wire a HIBP
  k-anonymity check. Do not mistake the placeholder for a check.

### MFA / TOTP (implemented, per-user, opt-in in the demo)

`TotpService` is a real RFC 6238 implementation (SHA-1, 6 digits,
30-second steps, ±1 step window, constant-time compare).
Enrol: `POST /auth/demo/mfa/enroll` returns a secret and an
`otpauth://` URI to scan into an authenticator app, then
`POST /auth/demo/mfa/verify` with a code confirms enrolment.
When a user has MFA enrolled, login returns
`{mfaRequired: true, challengeToken}` (a 5-minute JWT that
authorises nothing else) and `POST /auth/demo/mfa/challenge`
exchanges a valid TOTP code for the token pair.
MFA is opt-in per user in the demo — a user without an enrolled
secret logs in with password only. Production must require MFA
for Owner/Admin; that enforcement is a named gap, not a claim.

### SSO / OIDC (interface only — no live integration claimed)

This API is a resource server: it validates bearer tokens, it does
not run a browser SSO login flow and it stores no client secret.
`GET /auth/oidc/config` publishes the configured provider
(issuer, client id, scopes, discovery URL) or reports that none is
configured. Wiring a real IdP is a configuration change
(`APP_AUTH_JWK_SET_URI`, issuer, audience, demo login off); the
browser login is then a frontend-to-IdP redirect. **No live
Google/GitHub SSO exists in this repo and none is claimed.**

### API keys (not used here)

ledgerflow has no API keys: service-to-service callers use JWTs
like everyone else. (The sibling project meterflow implements
scoped, hashed, revocable API keys for ingestion; see its
`SECURITY.md`.)

### Sessions

One refresh-token family = one signed-in device. Each family
records the device label (truncated `User-Agent`) and IP, and
`GET /auth/sessions` / `DELETE /auth/sessions/{familyId}` let a
user review and revoke their own sessions. A refresh-token replay
revokes the whole family (see "Token lifecycle").

## Authorisation — RBAC (implemented)

Roles, from the JWT `roles` claim (array of strings), mapped to
`ROLE_*` authorities by `JwtAuthenticationConverter`
(`SecurityConfig`): `OWNER` > `ADMIN` > `MEMBER` > `READ_ONLY`.
Each role includes the permissions below it; the controllers list
every allowed role explicitly — there is no hierarchy bean that
could silently widen access. A token with no recognised role can
authenticate but is authorised for nothing (deny by default).

### Endpoint × role matrix

| Endpoint | OWNER | ADMIN | MEMBER | READ_ONLY |
|---|:---:|:---:|:---:|:---:|
| `GET /api/v1/subscriptions`, `GET /api/v1/invoices`, `GET /api/v1/invoices/{id}`, `GET /api/v1/ledger/accounts/{a}/balance`, `GET /api/v1/ledger/verify-chain`, `GET /api/v1/reconciliation/exceptions`, `GET /api/v1/reconciliation/match-rate`, `GET /api/v1/metering/subscriptions/{id}/usage`, `GET /api/v1/dashboard/summary` | ✅ | ✅ | ✅ | ✅ |
| `POST /api/v1/subscriptions`, `POST /api/v1/subscriptions/{id}/cancel` | ✅ | ✅ | ❌ | ❌ |
| `POST /api/v1/ledger/postings` | ✅ | ✅ | ❌ | ❌ |
| `POST /api/v1/invoices/{id}/issue`, `POST /api/v1/invoices/{id}/mark-paid` | ✅ | ✅ | ❌ | ❌ |
| `POST /api/v1/invoices/{id}/void` | ✅ | ❌ | ❌ | ❌ |
| `POST /api/v1/reconciliation/run`, `POST /api/v1/metering/events` | ✅ | ✅ | ✅ | ❌ |
| `POST /auth/admin/invitations` | ✅ | ❌ | ❌ | ❌ |
| `GET /auth/admin/audit` | ✅ | ✅ | ❌ | ❌ |
| `GET /auth/sessions`, `POST /auth/logout`, `POST /auth/logout-all` | ✅ (own sessions) | ✅ | ✅ | ✅ |

Unauthenticated → **401**. Authenticated but unauthorised →
**403**. Wrong tenant → **403** for a header/claim conflict or a
token without a tenant claim; **404** for a resource id that
belongs to another tenant (indistinguishable from "not found", so
existence is never leaked). The 401 body never says which check
failed.

### Tenant scoping

The tenant comes from the JWT's `tenant_id` claim
(`TenantFilter` + `TenantContext`, cleared per request). An
`X-Tenant-Id` header, if sent, must equal the claim (403 on
mismatch). Subscription reads/writes are scoped by (id, tenant)
and the dashboard MRR figure is computed over the caller's tenant
only. **Honest boundary (ADR 0006):** ledger, invoicing and
reconciliation rows are not yet tenant-partitioned — those
endpoints are authenticated and role-gated, but a second tenant's
rows are not separated there. Full partitioning (V4 migration +
Postgres RLS, as demonstrated in centledger) is a roadmap item.

### Role assignment / invitations (demo)

`POST /auth/admin/invitations` (OWNER only) creates a 48-hour,
single-use invitation naming a username, tenant and roles; the
token is returned to the inviter (no mail sender exists in the
demo — production emails it). Accepting it
(`POST /auth/demo/accept-invitation`, with a policy-checked
password) creates the user with exactly the invited tenant and
roles: the invitee cannot escalate by asking for more.

### Audit log

Every authorisation-relevant decision is audit-logged
(`AuditLogService`, structured log lines + a bounded in-memory
ring readable at `GET /auth/admin/audit`): login success/failure,
lockouts, passwordless bootstrap, MFA enrol/verify, token refresh,
refresh-token reuse (theft signal), logout / session revocation,
invitations, and permission-denied (403) decisions. No secrets
are ever logged.

## Transport, headers, CORS, CSRF, cookies

- **Security headers** (set in `SecurityConfig`, on every
  response including errors): `Content-Security-Policy:
  default-src 'none'; frame-ancestors 'none'; base-uri 'none';
  form-action 'none'`, `X-Frame-Options: DENY`,
  `X-Content-Type-Options: nosniff`,
  `Referrer-Policy: no-referrer`,
  `Permissions-Policy: camera=(), microphone=(), geolocation=()`,
  and HSTS (1 year, subdomains) when `app.auth.hsts-enabled`
  (on behind TLS, off locally on plain HTTP).
- **CORS:** only the configured dashboard origins
  (`app.auth.cors-allowed-origins`, default
  `http://localhost:3000/3001/3002`) may call the API;
  `Access-Control-Allow-Origin` is never a wildcard.
- **CSRF / cookies:** the API sets no auth cookies — auth is a
  Bearer token, so there is no CSRF surface on the API. The
  dashboard stores tokens in `sessionStorage` (cleared when the
  tab closes); the trade-off is documented in
  `frontend/lib/auth.ts` — an XSS flaw could read the token, which
  is why access tokens live only 15 minutes and refresh reuse is
  detected. A production deployment should use `HttpOnly`,
  `Secure`, `SameSite=Strict` cookies behind a same-origin BFF, or
  a real IdP, instead.
- **Rate limiting:** auth endpoints are rate-limited per IP
  (30 mutating `/auth/**` requests/minute, 429 + `Retry-After`,
  `AuthRateLimitFilter`) on top of the per-username lockout.
  Business APIs have no rate limiting yet (roadmap; the pattern is
  demonstrated in meterflow). No CAPTCHA is implemented — a fake
  CAPTCHA widget would be security theatre; the docs record where a
  real CAPTCHA belongs (in front of login in production).

## Secrets handling

- No secrets in the repo, in code, in logs or in tests. Database /
  Kafka / Redis credentials come from environment variables; the
  only credentials in `docker-compose.yml` are local demo defaults
  (`ledgerflow` / `ledgerflow`, Grafana `admin` / `admin`) and the
  documented demo-login passwords (below) — local-only, change
  them for any non-local use. `.gitignore` excludes `*.env`,
  `*.pem`, `*.key` and `*secret*`; `.env.example` documents the
  variable names with placeholder values only.
- Demo passwords are set via environment (`DEMO_PASSWORD_*`,
  defaults in `docker-compose.yml`); they are policy-checked and
  bcrypt-hashed at startup and never persisted.

### Demo credentials (local demo only — change before any shared use)

| User | Password (default) | Tenant | Roles |
|---|---|---|---|
| `demo-owner` | `Demo-Owner-2026!` | `demo-tenant` | OWNER |
| `demo-admin` | `Demo-Admin-2026!` | `demo-tenant` | ADMIN |
| `demo-member` | `Demo-Member-2026!` | `demo-tenant` | MEMBER |
| `demo-reader` | `Demo-Reader-2026!` | `demo-tenant` | READ_ONLY |

## Key rotation runbook

- **Demo signing key:** ephemeral — restart the app. Every token
  issued before the restart stops validating; users sign in again.
- **Real IdP:** rotate at the IdP; the resource server picks up the
  new JWKS automatically (it fetches the JWKS URI). No app restart
  or code change is needed. Keep the old key published until the
  last 15-minute access token expires.
- **Demo user passwords:** change the `DEMO_PASSWORD_*`
  environment variable and restart; then `POST /auth/logout-all`
  for the affected user to kill existing sessions.
- **Refresh-token families:** revoke per session
  (`DELETE /auth/sessions/{familyId}`) or per user
  (`POST /auth/logout-all`).

## Incident response

- **Leaked access token:** it dies on its own within 15 minutes.
  Immediately: `POST /auth/logout-all` for the user (revokes all
  refresh families, denylists the current access token), then check
  `GET /auth/admin/audit` for `permission_denied` / unusual
  `login_success` entries from unfamiliar IPs, and rotate the
  demo signing key (restart) if the leak may be systemic.
- **Leaked refresh token:** it is single-use, so any use after the
  legitimate rotation triggers reuse detection and revokes the
  whole family automatically; still run `logout-all` for the user
  and check the audit log for `refresh_token_reuse`.
- **Compromised account (password known):** change the
  `DEMO_PASSWORD_*` variable, restart, `logout-all` the user,
  review the audit log, and re-issue an invitation if the account
  must be recreated. In production the equivalent is: force a
  password reset, revoke all sessions at the IdP, and require MFA
  re-enrolment.
- **Suspected cross-tenant access:** the audit log records every
  403; a `permission_denied` burst from one user is the signal.
  Tenant-scoped lookups return 404 for foreign ids, so a
  successful cross-tenant read would appear as an unexpected 200
  in access logs, not in the audit log — check both.

## What is implemented (beyond auth)

- **Tenant isolation (subscriptions):** claim-derived tenant,
  header-mismatch 403, tenant-scoped reads/writes, wrong-tenant
  ids return 404. Dashboard MRR is tenant-scoped.
  Tested: `TenantFilterTest`, `SubscriptionTenantIsolationTest`,
  `TenantFilterAuthTest`, `AuthSecurityTest`.
- **Idempotency-Key enforcement:** replay returns the stored
  response, a key reused for a different request is 409, keys are
  scoped per tenant, durable Postgres fallback when Redis is down.
- **Input validation:** Bean Validation on request bodies,
  tenant validation, ledger lines reject negative amounts and
  lines that are both debit and credit.
- **Error handling:** single `{ "error": "..." }` envelope; stack
  traces are never returned to clients.
- **Dependency / vulnerability scanning:** GitHub dependency
  review on PRs, Dependabot weekly, npm audit on the frontend;
  OWASP Dependency-Check is the recommended local Java scan (no
  NVD key committed).

## What is NOT implemented (honest gaps)

- **Tenant partitioning of ledger / invoicing / reconciliation
  tables** (no RLS there yet) — see "Tenant scoping" above.
- **Rate limiting on business APIs** (auth endpoints only).
- **Live breached-password checking** (interface in place, no-op
  in the demo).
- **MFA enforcement for Owner/Admin** (opt-in per user in the demo).
- **A production IdP / live SSO** — the demo issuer is local-only.
- **Stripe webhooks:** not implemented in ledgerflow (see
  `docs/payments-extension.md`). The sibling project centledger has
  the Stripe webhook implementation.
- **SOC 2 / PCI:** nothing here claims a certification or a
  production audit.

## Security tests

`ledgerflow-app/src/test/java/com/ledgerflow/app/security/` —
`AuthSecurityTest` (401 unauthenticated, 401 expired/invalid
token, 403 wrong role, 403 wrong tenant / header mismatch,
404 wrong-tenant cancel, Owner/Admin/Member happy paths,
security headers, CORS allow/deny),
`DemoTokenServiceTest` (real RS256 issue/verify, issuer,
audience, expiry, tamper, refresh rotation, replayed-refresh
family revocation, revoked-access-token rejection, MFA challenge),
`AuthControllerTest` (bcrypt login, identical 401 for unknown
user vs wrong password, lockout after 5 failures, MFA challenge
flow, refresh + logout denylist, invitations),
`TotpServiceTest` (RFC 6238/4226 vectors, skew window),
`LoginAttemptServiceTest` + `DemoUserStoreTest` (lockout timing,
password policy, bcrypt hashing),
`TenantFilterAuthTest` (claim authority, header mismatch 403).
Run with `mvn test`. These tests were written in an environment
without a JVM, so they are implemented but **not yet executed** —
run them and record the result before quoting a pass.

## The queued ledger-agent (note only — not built)

A fourth project, `ledger-agent`, is queued after these three
repos are live (see ADR 0012). It will be a separate service and
a client of this API, never a module of it: it authenticates with
its own scoped service identity (READ_ONLY by default, MEMBER for
proposing tools), and any acting tool (post a reversal, mark an
invoice paid, apply a match) requires an explicit human approval
record that the billing API enforces server-side — the agent
cannot approve its own actions. No agent code exists in this
repository; this section records the auth boundary so the API is
designed for it (scoped tokens, approval-gated writes, audit log)
and nobody mistakes the note for a built integration.

## If you deploy this

1. Put it behind TLS and an authenticating reverse proxy at minimum.
2. Set `app.auth.demo-enabled=false`, wire a real IdP
   (`APP_AUTH_JWK_SET_URI`, issuer, audience), and change every
   demo credential; use a secrets manager, not env files
   committed to the repo.
3. Enable Postgres RLS or tenant checks on the ledger/invoicing
   tables before serving a second tenant (ADR 0006).
4. Require MFA for Owner/Admin at the IdP, and wire the HIBP
   breached-password check.

## Responsible disclosure

This is a personal portfolio project, not a production service. If
you find a security issue in this code, please report it to the
repository owner (Mohammed Nawaz) rather than opening a public issue
with exploit details. No bug bounty is offered. The honest scope
above is the point: the gaps are labelled as gaps, and nothing here
claims a certification, an audit, or production readiness.
