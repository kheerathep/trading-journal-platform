# Phase 5 Frontend Architecture & Design Notes

## 1. Visual System (`Ocean Depths Desk`)
Guided by `.agents/skills/theme-factory/themes/ocean-depths.md` and `.agents/skills/frontend-design/SKILL.md` (and reviewed/approved with the user during Phase 5):

- **Base Palette:**
  - `Abyss Navy` (`#0f1722`) — viewport canvas
  - `Hull Slate` (`#162130`) — navigation rail & primary ledger panels
  - `Deck Navy` (`#1d2b3d`) — inputs, elevated popovers, table headers
  - `Harbor Teal` (`#2d8b8b` / `#39a5a5`) — primary brand accent & interactive focus
  - `Seafoam Mist` (`#a8dadc`) — secondary accent & active markers
  - `Ledger Cream` (`#f1faee`) — primary copy (`#a6b7c8` secondary, `#70859a` muted)
- **Semantic Market Accents:** Profit `#34b388`, Loss `#df5d67`, Warning `#d89b3c`, Cash Flow `#7fb5d5`.
- **Self-Hosted Typography:** Bundled locally via `@fontsource/plus-jakarta-sans` and `@fontsource/ibm-plex-mono` (no external CDN font requests); `IBM Plex Mono` (`font-variant-numeric: tabular-nums`) is reserved for numeric figures, prices, lots, MT5 tickets, timestamps, and token prefixes.

## 2. Architecture & Strict Invariants
- **Types Isolated from UI:** All API domain models live exclusively under `frontend/src/types/` (`api.ts`, `auth.ts`, `account.ts`, `mt5.ts`, `trade.ts`, `analytics.ts`, `risk.ts`, `ai.ts`).
- **Single Typed API Client:** `frontend/src/lib/apiClient.ts` injects `Authorization: Bearer <jwt>`, parses `ApiErrorResponse`, handles `401` logout/cache reset cleanly, and never logs tokens or passwords.
- **Strict Money-String Boundary:** Money and MT5 ticket/version fields stay `string` across types, tables, pure string/BigInt formatters (`frontend/src/lib/formatters.ts`), BigInt-scaled validators (`frontend/src/lib/validation.ts`), and forms. The **only** conversion to `number` occurs inside `adaptEquityCurveForChart()` in `apiClient.ts` right before passing points to Recharts. Verified with Vitest (`formatters.test.ts`, `apiClient.test.ts`).
- **Zero Mock Data & Resilient States:** Every view fetches live server state through TanStack Query with explicit loading, empty, and error-with-retry states (account fetch failures preserve persisted account selection and surface retry banners instead of false empty states; switching accounts resets stale digests, notices, and pagination).
- **Accessible Interactive Controls:** Accessible keyboard links on trade rows (`DashboardPage.tsx`, `TradesPage.tsx`), mobile drawer Escape/focus restoration (`AppShell.tsx`), and full WCAG dialog focus trap/restoration in `Modal.tsx`.
- **Day-1 Cuts Honored & User-Approved:**
  - Single chart: **Equity Curve** (`EquityCurveChart.tsx`) on Overview, showing pre-ledger baseline accounting alongside cash flow adjustments.
  - Accounts managed inside **MT5 Connections** via `AccountsModal.tsx` (with `mt5Login` optional on unlocked edit, and MT5 identity locked once EA telemetry or deals sync).
  - `TokenRevealModal.tsx` locks accidental Escape/backdrop dismissal and clears mutation caches on close.
  - Trade Detail journal edit ships 3 confirmed fields (`strategyTag`, `mistakeTags`, `journalNotes`), clears fields with empty string `""`, sends optimistic-lock `version`, and preserves unsaved drafts across `409` conflict reloads.
  - Risk Monitor leads with rule switches + delete confirmation modal + strict per-type Zod validation + deduplicated alert feed with expandable risk digest summaries.
