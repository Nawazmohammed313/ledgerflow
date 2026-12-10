# ADR 0013 — Real authentication & authorisation (supersedes ADR 0009)

- Status: Accepted
- Date: 2026-12-09
- Supersedes: ADR 0009 (which shipped v0.1 with no auth and the
  OAuth2/JWT design as a roadmap item)

## Context

ADR 0009 deliberately shipped v0.1 with no authentication and the
OAuth2/JWT + RBAC design documented as the production target. That
was honest for a first cut, but it left the flagship repo's API
open to anyone on the network and its tenant header forgeable.
The auth work is now done, in the shape ADR 0009 sketched, with
one deliberate difference: the demo ships a local demo issuer
instead of requiring an external IdP to run at all.

## Decision

- **Resource server:** the API is an OAuth2 JWT resource server
  (Spring Security, `security/SecurityConfig.java`). Tokens are
  validated for signature (JWKS), issuer, audience and expiry
  (60s clock skew), then against the logout denylist.
- **Demo issuer:** an ephemeral RSA-2048 keypair generated per
  process start (`DemoKeyService`), public key at
  `/.well-known/jwks.json`. Demo login issues 15-minute access
  tokens + rotating single-use refresh tokens with reuse detection
  (whole-family revocation). A real IdP replaces it by
  configuration (`app.auth.jwk-set-uri`, issuer, audience) with
  demo login disabled — no code change.
- **Passwords:** demo passwords come from the environment,
  policy-checked (≥ 12 chars, mixed classes) and bcrypt-hashed in
  memory at startup. Per-username lockout (5 failures / 15 min)
  plus per-IP rate limiting on `/auth/**`. Breached-password
  checking is an interface with a labelled no-op (HIBP
  k-anonymity is the production step).
- **MFA:** real TOTP (RFC 6238) enrolment/verification/challenge,
  per-user opt-in in the demo; enforcement for Owner/Admin is a
  named production gap.
- **SSO:** OIDC provider configuration only (`GET /auth/oidc/config`).
  No live Google/GitHub SSO is claimed; the API never stores a
  client secret.
- **RBAC:** Owner / Admin / Member / Read-only, enforced by
  `@PreAuthorize` on every controller (endpoint × role matrix in
  `SECURITY.md`). Deny by default; a token with no known role is
  authorised for nothing.
- **Tenant:** the JWT `tenant_id` claim is authoritative
  (`TenantFilter`); an `X-Tenant-Id` header must match it (403).
  Wrong-tenant resource ids return 404 (no existence leak).
- **Sessions & audit:** refresh-token families are per-device
  sessions (list/revoke); every auth decision is audit-logged
  (`AuditLogService`, `GET /auth/admin/audit`).
- **Invitations:** Owner-only, 48h single-use, invitee cannot
  escalate beyond the invited roles.
- **Headers/CORS:** CSP, frame denial, referrer/permissions
  policies, HSTS behind TLS; CORS allow-listed to the dashboard
  origins. No auth cookies, so no CSRF surface on the API.

## What is still demo-only (not production)

- The demo issuer and in-memory user/refresh/invitation/audit
  stores (restart resets them; production needs a real IdP and
  persisted stores).
- Tenant partitioning of ledger/invoicing/reconciliation tables
  (subscriptions + dashboard MRR are tenant-scoped; the rest are
  authenticated + role-gated but not tenant-partitioned).
- Rate limiting on business APIs (auth endpoints only).
- MFA enforcement, live breached-password checks, production IdP.

## Alternatives considered

- **Keep ADR 0009 (no auth, proxy in front):** rejected — the
  demo would still be unprotected by default and the tenant
  header forgeable by anyone who could reach the API.
- **HTTP Basic / hardcoded demo user:** rejected — a hardcoded
  credential in a billing repo is worse than the demo issuer, and
  Basic has no roles, no rotation and no revocation story.
- **Full external IdP in the compose stack:** rejected for the
  demo — it would dominate the one-command run. The resource
  server accepts a real IdP by configuration instead, which is
  the same integration point a production deployment uses.

## Consequences

- Every curl and the dashboard now sign in first (demo scripts
  and `frontend/lib/auth.ts` do this); unauthenticated calls are
  401, wrong-role calls are 403.
- The ledger-agent boundary (ADR 0012) now has an auth story to
  build on: the agent will be a scoped API client (READ_ONLY by
  default), with acting tools gated by human approval records
  enforced server-side.
