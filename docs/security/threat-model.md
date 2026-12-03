# Security Threat Model — Trading Journal Platform

This document describes the primary security threats and enforced mitigations across the backend, MQL5 Expert Advisor, and React web client. Every control listed below is implemented and backed by automated tests on MySQL 8 (Testcontainers) or unit suites.

---

## 1. Dual Authentication & Filter Chain Isolation (Implemented — Phase 2)

**Threat:** Mixing web JWT authentication and MT5 EA token authentication on a single filter chain risks unintended privilege crossover (e.g., an EA token calling web account/journal endpoints, or a web JWT impersonating an EA sync endpoint) or duplicate filter execution if Spring Boot auto-registers `@Component` filters globally.

**Mitigations:**
- Two separate `SecurityFilterChain` beans in `SecurityConfig`:
  - `@Order(1)` strictly matches `/api/v1/mt5/sync/**` and wires `EaTokenAuthenticationFilter` only (CSRF off, CORS off, stateless).
  - `@Order(2)` matches all remaining endpoints and wires `JwtAuthenticationFilter` only (CSRF off, strict frontend-origin CORS `http://localhost:5173`, stateless).
- Neither `EaTokenAuthenticationFilter` nor `JwtAuthenticationFilter` is annotated with `@Component`, preventing Spring Boot from registering them onto the global servlet filter chain.
- Verified in `Phase2AuthAccountsIT`: `JWT` on `/api/v1/mt5/sync/**` → `401`; `X-Integration-Token` on `/api/v1/accounts` and `/api/v1/auth/me` → `401`; Spring context contains zero global beans for either auth filter.

---

## 2. Token Leakage, Credential Guessing & Stale Access (Implemented — Phases 2–3)

**Threat:** Compromised database dumps, log files, MT5 journal tabs, or revoked/disabled accounts could allow attackers to replay integration tokens, brute-force short numeric MT5 logins, or reuse stale credentials.

**Mitigations:**
- **EA Integration Tokens:** Generated from 32 cryptographically random bytes (`SecureRandom`, 256-bit entropy, base64url), displayed **once** on create/rotate, and stored solely as a SHA-256 hex digest (`token_hash`) plus an 8-character display prefix (`token_prefix`).
- **Immediate Revocation & Status Checks:** Every EA request resolves `Mt5Integration` joined with `TradingAccount` and `User`; tokens are rejected immediately (`401`) if revoked, if `account_status != ACTIVE`, or if `user.status != ACTIVE`. Every JWT request verifies `user.status == ACTIVE`.
- **MT5 Login Privacy:** Because broker login IDs are short numeric values vulnerable to unsalted SHA-256 brute-force, `mt5_login_hash` uses **HMAC-SHA256** keyed with `MT5_LOGIN_PEPPER` (`>= 16` bytes enforced fail-fast at startup in `AppSecurityProperties`). Inputs restrict `mt5Login` to digits (`^[0-9]{1,32}$`), API responses expose only `mt5_login_masked` (`****1234`), and mutating `mt5Server` / `mt5Login` via `PATCH` is rejected (`409 MT5_IDENTITY_LOCKED`) once deals or EA telemetry exist. Archiving an account (`DELETE` or `PATCH` to `ARCHIVED`) immediately revokes its active `Mt5Integration`.
- **Passwords, Timing Defense & Throttling:** User passwords use BCrypt (cost 12). On unknown emails, `AuthService` performs an equalizing BCrypt match against a dummy hash to prevent email-existence timing enumeration. Failed logins are throttled per `(email, IP)` (`5` failures / 15-minute sliding window → `429`) in `LoginThrottleService` with a `10,000`-key capacity bound and expired/oldest eviction. JWTs use HS256 with a required `>= 32`-byte secret enforced at startup and a 2-hour MVP access token lifetime.
- **OpenAPI / Swagger Production Exposure:** `/v3/api-docs` and `/swagger-ui.html` are disabled and require authentication by default (`application.yml`), and are permitted unauthenticated only in `dev` / `test` profiles (or when `SPRINGDOC_ENABLED=true`).
- **Zero Secret Logging:** `Authorization`, `X-Integration-Token`, passwords, Discord webhook URLs, and raw tokens are never logged (verified via `OutputCaptureExtension` in `Phase2AuthAccountsIT` and `RiskRuleEngineServiceTest`). `TradingJournalSync.mq5` never prints `InpIntegrationToken` to the MT5 Experts tab.

---

## 3. Broken Object-Level Authorization / IDOR (Implemented — Phases 2 & 4)

**Threat:** An authenticated user guesses or enumerates another user's UUID for accounts, integrations, trades, journal updates, recompute triggers, analytics, AI digests, risk rules, or risk alerts.

**Mitigations:**
- Structural enforcement at the repository layer: every user-facing query requires the authenticated `userId` (`findByIdAndUserId` or joined ownership predicates through `tradingAccount.user.id`).
- Foreign or missing resources always return **`404 Not Found`** (never `403 Forbidden`) to prevent resource existence disclosure.
- Verified end-to-end across all controllers: 9 account/integration IDOR checks in `Phase2AuthAccountsIT` and 14 trade/analytics/risk/AI IDOR checks in `RiskRuleEngineServiceTest`.

---

## 4. Abuse, Payload Size & EA Account Spoofing (Implemented — Phases 1 & 3)

**Threat:** Oversized JSON payloads exhausting JVM memory, raw JSON float corruption on monetary fields, or a misconfigured MT5 terminal sending deals from the wrong broker account into a bound journal account.

**Mitigations:**
- `RequestBodySizeLimitFilter` (`@Order(HIGHEST_PRECEDENCE)`) enforces a configurable byte cap (`MAX_REQUEST_BODY_BYTES`, default 1 MB) on both `Content-Length` and chunked request streams (`413 PAYLOAD_TOO_LARGE`, verified in `Phase1ConfigHardeningTest`).
- Sync endpoints derive `tradingAccountId` exclusively from `EaTokenPrincipal` (never trusting a client-supplied account ID), cap batches to `<= 100` deals, reject raw JSON numeric floats on `BigDecimal` fields (`StrictBigDecimalStringDeserializer` → `400`), and verify payload `(mt5Login, mt5Server)` HMAC matches the bound account (`403` on mismatch, verified in `Mt5SyncIdempotencyTest`).
- `account_mode` (`HEDGING` / `NETTING`) is reported solely by the EA (`ACCOUNT_MARGIN_MODE`) and guarded against unexpected mode flips once trading deals exist (`409 ACCOUNT_MODE_CONFLICT`).

---

## 5. AI Prompt Injection & Webhook SSRF (Implemented — Phase 4, Hardened — Phase 6)

**Threat:** Untrusted broker deal `comment` or trader `journal_notes` could attempt prompt injection against an LLM digest agent; arbitrary webhook URLs could enable SSRF against internal metadata services (`169.254.169.254`) or Discord `@everyone` mention spam; external LLM/Discord failures could drop or roll back risk alerts.

**Mitigations:**
- **Read-Only Server-Bound Tools:** `TradingDataTools` executes strictly read-only repository queries with `tradingAccountId` bound server-side (never exposed as an LLM-chosen parameter) and forbids free-form SQL.
- **Untrusted Data Framing:** `TradingDataTools.wrapUntrustedText(...)` strips control characters, neutralizes closing-tag breakouts (`</untrusted_user_data>` → `[redacted-tag]`), truncates notes to 240 chars, and wraps user/broker text inside `<untrusted_user_data>...</untrusted_user_data>` delimiters.
- **LLM Fallback Isolation:** `RiskDigestAgentService` wraps primary digest calls in `try/catch` and falls back to deterministic `TemplateDigestGenerator` on any failure.
- **Webhook SSRF Allowlist & Mention Suppression:** `DISCORD_WEBHOOK_URL` is configured solely via environment variable (never stored in the DB — `RiskRuleEngineService` explicitly rejects URLs inside `notifyChannels` with `400 INVALID_NOTIFY_CHANNELS`). `WebhookNotifierService` enforces HTTPS-only delivery restricted to `discord.com` / `discordapp.com` under `/api/webhooks/*`, suppresses mentions via `"allowed_mentions": {"parse": []}`, retries up to 3 times asynchronously (`@Async`), redacts the webhook URL from logs/DB errors, and runs post-commit so alert persistence never rolls back.
- Verified in `WebhookAndAiSecurityTest`, `RiskRuleEngineServiceTest`, and `Phase6HardeningIT`.

---

## 6. Web Frontend Token Handling & Client-Side Defenses (Implemented — Phase 5)

**Threat:** XSS injection or DOM compromises attempting to exfiltrate user JWTs or captured one-time EA integration tokens from client memory; accidental premature dismissal of one-time MT5 integration tokens; stale account/user state leaking across sessions.

**Mitigations:**
- **JWT Storage & MVP Tradeoff:** For the MVP SPA, access tokens (2-hour expiry) are stored in `localStorage` under a single key (`meridian_ledger_jwt_v1`), cleared immediately on explicit sign-out or any `401` API response, and paired with `queryClient.clear()` to wipe all cached financial data on user switch/logout. Moving to HttpOnly `SameSite=Lax/Strict` cookies is tracked as a post-MVP hardening step.
- **XSS Prevention & Self-Hosted Assets:** All server-returned fields (including untrusted broker deal `comment`, trade journal notes, and AI/template digest text) are rendered exclusively as escaped React text nodes (`<pre>`, `<span>`, `<p>`) with zero `dangerouslySetInnerHTML`, `eval`, or inline HTML template interpolation. Fonts are self-hosted via `@fontsource` packages so zero external font CDN origins are queried.
- **One-Time EA Integration Token Hygiene:** `TokenRevealModal` disables Escape, backdrop click, and top-right close dismissal so traders cannot lose the 256-bit token accidentally before copying; closing via explicit confirmation resets `createMutation`/`rotateMutation` state (`gcTime: 0`) so plaintext `integrationToken` does not remain resident in TanStack Query mutation cache.
