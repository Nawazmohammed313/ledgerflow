# LedgerFlow Dashboard

Next.js 14 / TypeScript dashboard for the LedgerFlow billing platform.
All data comes from the Java API (`http://localhost:8080` by default);
every page shows loading, error, and empty states instead of failing
silently. All data shown is synthetic demo data from the backend seed
script — no real customer data is displayed.

## Run

```bash
npm install
npm run dev   # http://localhost:3000
```

Or with Docker Compose (profile `ui`, from the repo root):

```bash
docker compose --profile ui up -d dashboard   # http://localhost:3002
```

The API is expected at `http://localhost:8080` (see `next.config.js`
rewrites, or set `NEXT_PUBLIC_API_BASE_URL` — copy `.env.local.example` to
`.env.local`). Start the backend first with `docker compose up -d`
from the repo root.

## Pages

- `/` — Billing overview: MRR, match rate, p99 latency (shown as
  "Not measured" until a benchmark is run), exceptions count, plus
  subscriptions-by-status and invoices-by-status charts. Refreshes
  every 60 seconds.
- `/login` — Sign-in (demo issuer) + TOTP second step + MFA setup.
- `/subscriptions` — Subscription list with search and status filter.
- `/invoices` — Invoice list with status filter, open balance total,
  and invoices-by-status chart.
- `/reconciliation` — Live match rate, open-exception count, and a
  run control (POST `/api/v1/reconciliation/run?date=…`) showing which
  rule matched each transaction (EXACT / HEURISTIC / NONE).
- `/exceptions` — Reconciliation exceptions queue. Unmatched
  transactions are never auto-posted.
- `/ledger` — Hash-chain verification (`GET /api/v1/ledger/verify-chain`)
  and per-account balances. Read-only; posting is via the API.

## Components

- `components/DataTable.tsx` — generic typed table with an empty state.
- `components/BarChart.tsx` — dependency-free SVG bar chart.
- `components/StatCard.tsx`, `components/StatusBadge.tsx` — stat cards
  and status pills.
- `components/State.tsx` — shared loading / error / empty states and
  refresh button.
- `lib/api.ts` — typed fetch client for every dashboard endpoint.
- `lib/useApi.ts` — hook for loading / error / refresh (+ polling).
- `components/Nav.tsx` — primary navigation with a hamburger menu on phones.

## Responsive design

Mobile-first; the dashboard is usable at 320px, 768px, 1024px, and
1440px+ with no page-level horizontal scroll, no clipped text, and no
overlapping elements.

- Navigation (`components/Nav.tsx`): desktop links in the header bar;
  below 768px they collapse behind a hamburger button that opens a
  stacked menu.
- Grids stack: stat cards are 1 column on phones, 2 from `sm`, 5 on
  `lg`; the two chart cards stack below `lg`; the reconciliation
  summary cards are 1 column on phones, 2 from `sm`.
- Tables (`components/DataTable.tsx`): scroll horizontally inside
  their card on narrow screens; cells stay on one line by default and
  long sentence-like columns wrap (`wrap`).
- Charts (`components/BarChart.tsx`): the SVG measures its container
  (ResizeObserver) and redraws in real pixels, so text stays readable
  at any width; on narrow screens value labels are dropped and every
  nth x-axis label is shown so labels never overlap.
- Touch targets: buttons, inputs, selects, and textareas are at least
  44px tall on phones (see `app/globals.css`), mobile-menu links are
  44px, and form text is 16px on phones so iOS Safari does not
  auto-zoom on focus. No text smaller than 12px anywhere.
- `app/globals.css` also guards against page-level horizontal scroll
  (`overflow-x: clip`); long ids and URLs break inside their
  containers (`break-all` / `break-words`).

Verification (Dec 2026): widths 320 / 768 / 1024 / 1440 checked by
code inspection (Tailwind classes, overflow utilities, viewport meta,
container widths) plus `npm run typecheck`, `npm test`, and
`npm run build` — all passing. No live browser render was run in the
build VM (no browser binary available; the Playwright Chromium
download failed), so this is inspection + build verification, not a
visual check — re-check visually in a real browser at 320px before
relying on it.

Queued ledger-agent: when its frontend is built, it must meet this
same responsive baseline (320/768/1024/1440, hamburger nav,
scrollable tables, fluid charts, 44px touch targets). Ledger-agent
itself is not built here; this is only the recorded requirement.

## Auth — demo issuer (sign in first)

The API is an OAuth2 JWT resource server: every call needs a Bearer
token. Sign in at `/login` (demo users in the repo `SECURITY.md`:
`demo-owner` / `demo-admin` / `demo-member` / `demo-reader`, tenant
`demo-tenant`). `lib/auth.ts` holds the token handling: sign-in,
TOTP second step, refresh-token rotation on 401 (one retry, then
redirect to `/login`), logout (revokes server-side), role helpers
(`canWrite`, `canRunOperations`, `isOwner`) that hide or disable
actions the role cannot do — the API enforces the same rules with
403, so the UI gating is convenience, not the control. Tokens live
in `sessionStorage` (cleared when the tab closes); the trade-off is
documented at the top of `lib/auth.ts`. The demo issuer is local
only — see `SECURITY.md` and ADR 0013; a real IdP replaces it by
configuration.

## Honest gaps

- **DLQ depth is not charted.** No v0.1 API endpoint exposes it.
  Failed metering events go to the Kafka dead-letter topic; replay is
  a deliberate, audited operation — see `docs/runbooks.md`.
- **No ledger-entry list.** There is no list endpoint for ledger
  entries in v0.1, so `/ledger` shows chain verification and balances
  only; the hash chain is what proves completeness.
- **p99 is "Not measured"** until a benchmark run records it in
  `docs/load-test-results.md`. The UI never invents a latency number.
- Charts are client-side SVG rendered from API aggregates; there is
  no live WebSocket feed yet — pages poll (60 s on the overview and
  reconciliation pages) or refresh on demand.
