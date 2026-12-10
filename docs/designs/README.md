# Designs — ledgerflow

## Source — Creative Edition (primary)

The dashboard design lives in Figma. The **Creative Edition** is the
primary design reference:

- **Figma file (Creative Edition):** [Portfolio Dashboards — Creative Edition](https://www.figma.com/design/FBEvMPzevFP2onNqQLT1qz) (fileKey `FBEvMPzevFP2onNqQLT1qz`)

The earlier edition is kept as a reference:

- **Figma file (earlier edition):** [Portfolio Dashboards — ledgerflow, meterflow, centledger](https://www.figma.com/design/WVL3tofXfwrW1su0IsWdMS) (fileKey `WVL3tofXfwrW1su0IsWdMS`)

The Figma files are the source of truth for the design. This folder
holds only exports of them, for readers who do not have Figma access.

## Exports in this folder

### Creative Edition (primary)

- [`figma-creative-ledgerflow.png`](figma-creative-ledgerflow.png)
  — 223,834 bytes, 1440 × 960 px, exported December 2026.
  MD5 `7cbc6080e4d1ab0c23849c154229e481`.

What the PNG shows — a dark premium dashboard:

- A gradient hero, teal to blue to purple, headed "Billing,
  reconciled to the cent.", with a "LIVE · DEMO" badge and the
  sub-line "Subscriptions · Invoices · Double-entry ledger ·
  Two-phase reconciliation".
- Four KPI cards: Monthly recurring revenue $219.95 (▲ 12.4% vs last
  month), Active subscriptions 3 (2 PRO · 1 STARTER), Reconciliation
  match 50.0% (1 exception to review), Ledger integrity 100% (Hash
  chain verified).
- A "Revenue — last 7 days" bar chart (Mon–Sun; the Saturday bar is
  highlighted in teal) and a "Reconciliation" donut at 50% (Matched —
  2 invoices, Exception — 1 bank row, Review queue — 1 item).
- A "Live activity" strip with timestamped lines: an invoice paid, a
  webhook processed once (idempotent), a bank transaction flagged for
  review.

The React UI in `frontend/` follows this Creative Edition styling —
dark premium theme, gradient hero, KPI cards, charts — without
claiming pixel-perfect parity with the Figma frames.

### Earlier edition

- [`figma-design-system-ledgerflow.png`](figma-design-system-ledgerflow.png)
  — 103,941 bytes, 1330 × 2048 px, exported December 2026.
  MD5 `b5bc27d57097ca555c3cd8e2a6f8a162`.

What the PNG shows:

- The shared design system: colour swatches (Navy / Ink, Teal / Primary,
  Blue / Accent, Slate / Muted, Background), Inter type scale, and the
  responsive rules (Desktop 1440 px, Tablet 768 px, Mobile 390 px —
  cards stack, tables scroll / collapse, nav collapses).
- The ledgerflow Overview dashboard as a desktop frame: Active
  subscriptions 3, MRR $219.95, match rate 50.0%, and recent activity
  (invoices matched, one bank transaction in the exceptions queue).
- The same overview as a mobile frame: cards stacked vertically, nav
  collapsed to a menu.

## How to view them

Open a PNG in any image viewer, or open it on GitHub from the repo
root (`docs/designs/figma-creative-ledgerflow.png`,
`docs/designs/figma-design-system-ledgerflow.png`). For the editable
design, tokens, and any other frames, open the Figma files linked
above.

## What these are not

These PNGs are Figma design exports. They are **not** screenshots of
the running product — the values in the frames are the synthetic demo
data used by the design, and the live UI is the Next.js app in
`frontend/` (see the main README).

## Keeping the exports current

If the Figma designs change later, re-export the affected frames and
replace the PNG in this folder. Do not leave a stale export in place:
an export that no longer matches the Figma file is worse than no
export, because it silently misdescribes the design. When replacing
a file, update the size / dimensions noted above in this README.
