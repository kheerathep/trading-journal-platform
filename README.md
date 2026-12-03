# Trading Journal & Analytics Platform (Meridian Ledger)

A self-hosted trading journal, performance analytics, and automated risk-monitoring platform built for **MetaTrader 5** traders using a **read-only Expert Advisor**.

> **Read-Only Guarantee:** The MT5 integration never executes orders (`OrderSend`), never sends trade signals, and never stores broker passwords. All monetary arithmetic runs server-side in `BigDecimal` / MySQL `DECIMAL` with UTC timestamps end-to-end.

---

## Architecture Overview

```mermaid
flowchart LR
    subgraph Clients ["Clients"]
        WebUI["React + Vite + TypeScript Web App (JWT)"]
        MT5EA["MQL5 Read-Only EA OnTimer (X-Integration-Token)"]
    end

    subgraph Security ["Spring Security Dual Filter Chain"]
        Chain1["Order 1: /api/v1/mt5/sync/** (EaTokenAuthenticationFilter)"]
        Chain2["Order 2: /api/v1/** (JwtAuthenticationFilter)"]
    end

    subgraph Backend ["Spring Boot 3.3.5 (Java 21)"]
        Sync["Mt5SyncService (PESSIMISTIC_WRITE + Dedupe)"]
        Norm["TradeNormalizationService (Pure Recompute + Allocations)"]
        Analytics["AnalyticsService (BigDecimal + Cash-Flow Adjusted DD)"]
        Risk["RiskRuleEngineService (Account Timezone + period_key)"]
        Digest["RiskDigestAgentService (Template / Pluggable LLM)"]
        Webhook["WebhookNotifierService (@Async Discord + SSRF Guard)"]
    end

    DB[("MySQL 8.0 UTC (8 Tables, Flyway V1)")]

    MT5EA --> Chain1 --> Sync --> DB
    Sync -. "AFTER_COMMIT" .-> Norm --> DB
    Norm -. "AFTER_COMMIT" .-> Risk --> DB
    Risk -. "AFTER_COMMIT" .-> Digest --> Webhook
    WebUI --> Chain2 --> Analytics --> DB
    Chain2 --> Norm
```

### Tech Stack
- **Backend:** Java 21, Spring Boot 3.3.5, Spring Security 6 (dual `SecurityFilterChain`), Spring Data JPA + Hibernate 6 (`ddl-auto=validate`), Flyway, JJWT 0.12.6, SpringDoc OpenAPI 2.6.0, Testcontainers MySQL 8
- **Database:** MySQL 8.0 (`--default-time-zone=+00:00`, `utf8mb4`, `DATETIME(3)`, `DECIMAL(19,4)/(19,8)/(12,4)`, `BIGINT UNSIGNED` tickets)
- **MT5 Client:** Single-file read-only MQL5 Expert Advisor (`mt5/Experts/TradingJournalSync.mq5`, v1.0.1)
- **Frontend:** React 18, Vite 6, TypeScript 5.8, Tailwind CSS 4, TanStack Query 5, React Hook Form + Zod 4, Recharts, Vitest, self-hosted `@fontsource` fonts (`Ocean Depths Desk` dark fintech theme)

---

## Prerequisites

- **Docker & Docker Compose** (running daemon — required for local MySQL 8 and backend Testcontainers suites)
- **Java 21** (e.g., Homebrew `openjdk@21` on macOS) and **Maven 3.9+**
- **Node.js 20+** and **npm 10+**
- **Python 3** & **`curl`** (for running the offline Phase 3 fixture seed script)

---

## Clean-Clone Quickstart

### 1. Configure Environment
For **local development** (`SPRING_PROFILES_ACTIVE=dev`), `docker-compose.yml` and `backend/src/main/resources/application-dev.yml` already align on safe dev-only defaults (`tj_app` / `tj_dev_password` + dev JWT/pepper secrets), so you can boot immediately without creating a root `.env` file.

For **custom or production environments**, copy the templates and replace every placeholder **before** running `docker compose up -d`:
```bash
cp .env.example .env
cp frontend/.env.example frontend/.env
```
> **Note:** In non-dev profiles, `DB_USER`, `DB_PASSWORD`, `JWT_SECRET` (`>= 32` bytes), and `MT5_LOGIN_PEPPER` (`>= 16` bytes) have no defaults and are enforced fail-fast at startup (`AppSecurityProperties`).

### 2. Start MySQL 8 (UTC)
```bash
docker compose up -d
```
Wait until `trading-journal-mysql` reports `(healthy)`:
```bash
docker compose ps
```

### 3. Run Backend Tests (Testcontainers MySQL 8)
Run from the repository root:
```bash
mvn -f backend/pom.xml test
```
> **macOS note:** If your default `java` is not Java 21, prefix with `JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home`.

### 4. Start the Spring Boot Backend
Run from the repository root:
```bash
SPRING_PROFILES_ACTIVE=dev mvn -f backend/pom.xml spring-boot:run
```
Verify readiness:
- Health check: `curl http://localhost:8080/actuator/health` → `{"status":"UP"}`
- OpenAPI / Swagger UI (enabled in `dev` profile only): `http://localhost:8080/swagger-ui.html` (`http://localhost:8080/v3/api-docs`)

### 5. Seed Demo Data Offline (No MT5 Terminal Required)
In a second terminal, replay the Phase 3 fixtures (heartbeat + deposit + EURUSD win + XAUUSD partial close + GBPUSD loss + withdrawal + idempotency replay):
```bash
./fixtures/mt5/seed_phase3.sh http://localhost:8080
```
Default seeded demo login:
- **Email:** `demo.trader@tradingjournal.local`
- **Password:** `DemoPass!2026`

### 6. Build, Test, and Start the Frontend
From the repository root (in a second terminal):
```bash
npm --prefix frontend install
npm --prefix frontend test
npm --prefix frontend run lint
npm --prefix frontend run build
npm --prefix frontend run dev
```
Open `http://localhost:5173` and sign in with the seeded demo credentials (or register a new account).

---

## Environment Variables

### Backend (`.env` — see [.env.example](.env.example))
| Variable | Required (Prod) | Default (`dev`) | Description |
| :--- | :---: | :--- | :--- |
| `SERVER_PORT` | No | `8080` | HTTP port for Spring Boot |
| `DB_HOST` / `DB_PORT` / `DB_NAME` | No | `localhost` / `3306` / `trading_journal` | MySQL 8 connection target (UTC session enforced in JDBC URL) |
| `DB_SSL_MODE` / `DB_POOL_MAX` | No | `DISABLED` / `5` | MySQL TLS mode (`REQUIRED` for Aiven/cloud MySQL 8) and Hikari pool cap |
| `DB_USER` / `DB_PASSWORD` | Yes | `tj_app` / `tj_dev_password` | Application database credentials matching `docker-compose.yml` |
| `DB_ROOT_PASSWORD` | Docker only | `root_dev_password` | MySQL container root password (`docker-compose.yml`) |
| `JWT_SECRET` | Yes (`>= 32B`) | dev-only key | HS256 JWT signing secret |
| `JWT_ACCESS_EXPIRATION_MS` | No | `7200000` (2 hours) | Web access token TTL in milliseconds |
| `MT5_LOGIN_PEPPER` | Yes (`>= 16B`) | dev-only pepper | HMAC-SHA256 pepper for hashing MT5 broker logins |
| `CORS_ALLOWED_ORIGINS` | No | `http://localhost:5173` | Allowed frontend origin(s) for web filter chain |
| `GOOGLE_CLIENT_ID` | No | *(empty — disabled)* | Google OAuth 2.0 Web Client ID for verifying Gmail ID tokens (RS256 JWKS) |
| `APP_FRONTEND_URL` | No | `http://localhost:5173` | Frontend origin used in password-reset links |
| `AUTH_DEV_RESET_PREVIEW` | No | `false` (`true` in `dev`) | Return one-time reset link preview in dev when SMTP is not configured |
| `SMTP_HOST` / `SMTP_PORT` | No | *(empty)* / `587` | Optional SMTP relay for sending password-reset emails (e.g., `smtp.gmail.com`) |
| `SMTP_USERNAME` / `SMTP_PASSWORD` | No | *(empty)* | SMTP credentials (for Gmail, use a Google App Password) |
| `MAIL_FROM` | No | `no-reply@meridianledger.local` | Sender address for password-reset emails |
| `MAX_REQUEST_BODY_BYTES` | No | `1048576` (1 MB) | Hard request body size cap (`413`) |
| `AI_DIGEST_MODE` | No | `template` | Digest implementation selector (`template` or `llm`) |
| `DISCORD_WEBHOOK_URL` | No | *(empty — skipped)* | HTTPS `discord.com` / `discordapp.com` `/api/webhooks/*` URL |
| `SPRINGDOC_ENABLED` | No | `false` (`true` in `dev`) | Expose `/v3/api-docs` and `/swagger-ui.html` outside dev/test |

### Frontend (`frontend/.env` — see [frontend/.env.example](frontend/.env.example))
| Variable | Default | Description |
| :--- | :--- | :--- |
| `VITE_API_BASE_URL` | `http://localhost:8080` | Base URL of the Spring Boot API |
| `VITE_GOOGLE_CLIENT_ID` | *(empty — disabled)* | Matching Google OAuth 2.0 Web Client ID for the Google Identity button |

---

## REST API Surface

| Group | Endpoints | Auth |
| :--- | :--- | :--- |
| **Auth & 2FA** | `POST /api/v1/auth/register`, `POST /api/v1/auth/login`, `POST /api/v1/auth/login/2fa`, `POST /api/v1/auth/google`, `POST /api/v1/auth/forgot-password`, `POST /api/v1/auth/reset-password`, `GET /api/v1/auth/me`, `POST /api/v1/auth/2fa/setup`, `POST /api/v1/auth/2fa/enable`, `POST /api/v1/auth/2fa/disable` | Public / Bearer JWT |
| **Accounts** | `GET/POST /api/v1/accounts`, `GET/PATCH/DELETE /api/v1/accounts/{accountId}` | Bearer JWT (`userId`-scoped) |
| **MT5 Connections** | `GET/POST /api/v1/mt5/connections`, `GET .../account/{accountId}`, `POST .../{id}/rotate`, `POST .../{id}/revoke` | Bearer JWT (`userId`-scoped) |
| **MT5 Sync (EA)** | `GET /api/v1/mt5/sync/ping`, `POST /api/v1/mt5/sync/heartbeat`, `POST /api/v1/mt5/sync/batches` | `X-Integration-Token` only |
| **Trades & Journal** | `GET /api/v1/trades`, `GET /api/v1/trades/{tradeId}`, `PATCH /api/v1/trades/{tradeId}/journal`, `POST /api/v1/accounts/{accountId}/trades/recompute` | Bearer JWT (`userId`-scoped) |
| **Analytics** | `GET /api/v1/analytics/accounts/{accountId}/summary`, `GET .../equity-curve`, `GET .../calendar` | Bearer JWT (`userId`-scoped) |
| **Risk Engine** | `GET/POST /api/v1/risk/accounts/{accountId}/rules`, `GET .../status`, `PATCH/DELETE /api/v1/risk/rules/{ruleId}`, `GET /api/v1/risk/alerts`, `POST /api/v1/risk/alerts/{alertId}/acknowledge` | Bearer JWT (`userId`-scoped) |
| **AI Digest** | `POST /api/v1/ai/accounts/{accountId}/digest`, `POST /api/v1/ai/accounts/{accountId}/ask` | Bearer JWT (`userId`-scoped) |

> **Strict JSON Contract:** All monetary/decimal fields (`BigDecimal`) and 64-bit unsigned MT5 tickets/IDs (`BigInteger`, `Long`) are serialized and accepted as **JSON strings** (raw JSON floats on `BigDecimal` fields are rejected with `400 MALFORMED_REQUEST_BODY`). All timestamps are ISO-8601 UTC.

---

## Automated Verification Suites

- **Backend (`mvn -f backend/pom.xml test` — 11 test classes on Testcontainers MySQL 8 & JUnit 5):**
  - `SchemaValidationIT` — Flyway V1–V3 9-table schema, Hibernate `validate`, max unsigned 64-bit `ulong` round-trip, plain-string money JSON
  - `Phase1ConfigHardeningTest` — `413` body-size cap (Content-Length + chunked), fail-fast `JWT_SECRET` (`>= 32B`) & `MT5_LOGIN_PEPPER` (`>= 16B`) validation, default `401` lock on `/v3/api-docs` & `/swagger-ui.html` when `SPRINGDOC_ENABLED=false`
  - `Phase2AuthAccountsIT` — Dual filter chain isolation, login throttling (`429`), timezone validation, HMAC login hashing, token lifecycle, 9 cross-user `404` IDOR checks, zero secret logging
  - `AuthSecurityUpgradeIT` — Strong password policy enforcement, TOTP 2FA setup/enable/login-challenge/disable + `MFA_CHALLENGE` token isolation, single-use SHA-256 forgot/reset password flow, Google OAuth signup/linking/2FA enforcement, zero secret logging
  - `TotpAndPasswordPolicyTest` — RFC 6238 TOTP generation/verification/clock-skew/URI, AES-256-GCM TOTP secret encryption round-trip, `PasswordPolicy.REGEX` coverage
  - `LoginThrottleServiceTest` — `MAX_TRACKED_KEYS` (`10,000`) memory-cap eviction defense against key-spray DoS
  - `Mt5SyncIdempotencyTest` — Batch replay idempotency, overlap cursor monotonicity, 100-deal cap, `403` spoof rejection, `409 ACCOUNT_MODE_CONFLICT`, `PARTIAL_BATCH_REJECTION` telemetry
  - `TradeNormalizationServiceTest` — Partial close PnL, swap/commission sum, Hedging & Netting `INOUT` leg split, `INCOMPLETE` exclusion, `BALANCE` cash-flow drawdown separation, journal preservation on re-sync
  - `RiskRuleEngineServiceTest` — Daily loss & losing-streak `period_key` dedupe, `WARNING` → `CRITICAL` progression, Day-1 initial-funding `MAX_DAILY_LOSS_PCT` calculation, async Discord webhook retry/failure isolation, 14 Phase 4 cross-user `404` IDOR checks
  - `WebhookAndAiSecurityTest` — Discord HTTPS host allowlist SSRF checks, `allowed_mentions` suppression, `<untrusted_user_data>` prompt-injection neutralization, LLM-to-template fallback
  - `Phase6HardeningIT` — Journal `@Version` optimistic lock `409` + empty-string field clearing, `notifyChannels` URL rejection (`400`), `409 RISK_RULE_HAS_ALERTS` delete guard, `Asia/Bangkok` local day-boundary daily-loss accumulation, `MT5_IDENTITY_LOCKED`, `PATCH ARCHIVED` token revocation, `/api/v1/mt5/sync/ping`, `/actuator/health` & `/v3/api-docs`
- **Frontend (`npm --prefix frontend test && npm --prefix frontend run lint && npm --prefix frontend run build`):**
  - `formatters.test.ts` — Pure string/`BigInt` decimal rounding, negative zero, FX vs commodity price padding, ratio-to-percent digit shifting, string-scaled validation bounds
  - `apiClient.test.ts` — `adaptEquityCurveForChart()` baseline handling and sole money-string → number chart boundary
  - `passwordPolicy.test.ts` — Strong password regex parity, 6-rule live checklist checks, and 4-level strength grading

---

## Documentation Index

- [Schema V1 Notes](docs/architecture/schema-v1-notes.md) — Precision types, unsigned 64-bit tickets, and 8-table relational model
- [Process Automation Map](docs/architecture/process-automation-map.md) — As-Is vs To-Be workflow and `AFTER_COMMIT` event pipeline
- [Frontend Architecture Notes](docs/architecture/frontend-notes.md) — `Ocean Depths Desk` theme tokens, strict money boundary, and Day-1 UI scope
- [Security Threat Model](docs/security/threat-model.md) — Dual-auth isolation, token lifecycle, IDOR, prompt injection, webhook SSRF, and frontend token hygiene
- [MT5 Setup Guide (Thai)](docs/guides/mt5-setup-guide-th.md) — Step-by-step WebRequest whitelist, EA compilation, inputs, checkpoints, and troubleshooting
- [Production Deployment Guide (Thai)](docs/guides/deploy-guide-th.md) — Step-by-step cloud deploy on Vercel + Render/Railway + Aiven MySQL 8, Google OAuth, Gmail SMTP, and MT5 HTTPS setup

---

## Known Limitations (MVP Scope)

1. **No Refresh Token:** Web JWT access tokens expire after 2 hours (`JWT_ACCESS_EXPIRATION_MS=7200000`); users sign in again upon expiration.
2. **SPA Token Storage:** Access tokens are stored in `localStorage` for MVP simplicity (paired with zero `dangerouslySetInnerHTML`, self-hosted fonts, and full React Query cache clearing on logout/401); migrating to HttpOnly cookies is planned post-MVP.
3. **In-Memory Login Throttling:** Failed-login rate limiting (`5` attempts / 15 min) is in-memory per JVM instance; multi-instance deployments should swap in a shared store (e.g., Redis).
4. **Deterministic Digest Default:** `TemplateDigestGenerator` is enabled by default (`AI_DIGEST_MODE=template`). A live LLM provider can be plugged into the `DigestGenerator` interface backed by read-only `TradingDataTools`.
5. **Active Risk Rule Types:** MVP evaluates `MAX_DAILY_LOSS_AMT`, `MAX_DAILY_LOSS_PCT`, and `MAX_CONSECUTIVE_LOSSES` (`MAX_DRAWDOWN_PCT` and `MAX_POSITION_LOT` are reserved in the schema/enum).
6. **Frontend Day-1 Cuts:** Overview ships one signature chart (**Equity Curve**); Accounts are managed via a modal inside **MT5 Connections**; Trade Detail journal editor exposes 3 fields (`strategyTag`, `mistakeTags`, `journalNotes`, while the backend API supports `emotionTag`, `rating`, and `initialRiskAmount`).
7. **MT5 Polling Only:** `TradingJournalSync.mq5` uses `OnTimer` polling (15–300s) with overlap deduplication rather than `OnTradeTransaction`, and is strictly read-only.
# trading-journal-platform
