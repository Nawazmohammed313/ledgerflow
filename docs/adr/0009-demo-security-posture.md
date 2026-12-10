# ADR 0009 — Demo security posture: no auth in v0.1, OAuth2/JWT as the production design

- Status: **Superseded by ADR 0013** (2026-12-09) — the OAuth2/JWT +
  RBAC design described here is now implemented, with a local demo
  issuer. This ADR is kept as history.
- Date: 2026-12-09

## Context

A billing API without authentication is not production-ready. The
question is whether v0.1 should ship a real auth implementation, a
fake one, or none — and say so plainly.

## Decision

Ship **no authentication in v0.1**, and document the gap
(`docs/security.md`) instead of faking it:

- The intended production design is the API as an **OAuth2 resource
  server validating JWTs**, with the tenant taken from a JWT claim
  (not the `X-Tenant-Id` header) and **RBAC roles** (`billing-admin`,
  `billing-read`, `recon-reviewer`) enforced on controllers.
- Until then, `X-Tenant-Id` is a demo tenant mechanism only, and the
  stack is for local use (`docker compose up` on localhost).

## Alternatives considered

- **HTTP Basic / a hardcoded demo user:** rejected — it would look like
  security while providing none, and a hardcoded credential in a
  billing repo is worse than an honest gap.
- **Full Spring Security + a local IdP in the compose stack:** rejected
  for v0.1 scope — it would dominate the demo (every curl needs a
  token flow) and delay the billing work this project exists to show.
  It is the first roadmap item in `CHANGELOG.md`.
- **API keys:** rejected — keys are not RBAC, and they would still
  need rotation and storage stories.

## Consequences

- Good: the demo runs in one command; the security story is explicit
  and reviewable; no false claims.
- Bad: the repo must never be deployed publicly as-is. The README and
  `docs/security.md` say this in plain language.
