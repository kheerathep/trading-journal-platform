---
name: trading-journal-rules
description: >-
  Authoritative global engineering rules, architectural invariants, and phase-by-phase
  addendums and cut lists for the Trading Journal Platform (Spring Boot 3 + MySQL 8 +
  MQL5 EA + React/TypeScript). Read and enforce on every phase.
---

# Trading Journal Platform — Global Rules & Phase Addendums

## 1. GLOBAL RULES (Apply to Every Phase)

- Work only on the current phase. Do not modify earlier-phase code without telling the user which file and why.
- **Money:** `BigDecimal` / `DECIMAL` only, never `double` / `float`. In JSON, money and MT5 tickets are strings.
- **All timestamps UTC.** Never log passwords, `Authorization` or `X-Integration-Token` headers.
- Every query on user data is scoped by authenticated `userId`; foreign resources return `404`.
- **Flyway:** never edit an applied migration; changes go in a new `V{n}` file.
- **Frontend:** `types/` separated from UI; no hardcoded mock data in pages.
- **MT5 sync is read-only:** no order execution, no signals, no broker credentials.
- **End of phase:** list files changed, run the verification commands, report REAL output. Never claim tests pass unless you ran them. Stop and wait for user approval.

---

## 2. ADDITIONAL RULES (Apply to Every Phase)

- **Database Tests:** Tests that touch the DB use **Testcontainers MySQL 8**, never H2.
- **Post-Commit Event Listeners:** Any event listener that writes to the DB MUST use `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` + `@Transactional(propagation = Propagation.REQUIRES_NEW)`, wrapped in `try/catch` that logs and never rethrows into the caller.
- **No Catch-and-Continue on `DataIntegrityViolationException`:** Never catch `DataIntegrityViolationException` inside a transaction to "continue" (it marks the transaction rollback-only). Pre-select existing keys, insert only new rows; unique keys are the last-resort safety net.
- **`account_mode` Source of Truth:** `account_mode` (`HEDGING` / `NETTING`) is reported by the EA (`ACCOUNT_MARGIN_MODE`), never entered by the user.
- **Spike Rule (30-min Cap):** If a mapping/config problem blocks progress for >30 minutes, switch to the simpler fallback, tell the user what was chosen and why, and continue.

---

## 3. PHASE-BY-PHASE SPECIFICATIONS & ADDENDUMS

### Phase 1 — Foundation & V1 Schema
- **Context:** `docker-compose.yml`, `pom.xml`, and `TradingJournalApplication.java` already exist; change them only where listed.
- **Step A (Spike, max 60 min):** Validate `Mt5Deal` + `Trade` + draft V1 with Hibernate `ddl-auto=validate`:
  - **(a) Unsigned IDs:** Try `BIGINT UNSIGNED` ↔ `BigInteger` via `columnDefinition`. If not clean within 30 min, fall back to `Long` + `BIGINT` for `external_deal_ticket` / `external_order_ticket` / `external_position_id` and keep `BigInteger`/unsigned only for `magic_number`. JSON still serializes all of them as strings.
  - **(b) Enums:** Keep `VARCHAR` columns in MySQL; add `@JdbcTypeCode(SqlTypes.VARCHAR)` on enum fields if Hibernate 6 `validate` expects native `ENUM`.
  - **(c) UUIDs:** `CHAR(36)` mapped with `@JdbcTypeCode(SqlTypes.CHAR)` / `String` (never `BINARY(16)`).
- **Step B (`V1__init_schema.sql`):** 8 tables (`users`, `trading_accounts`, `mt5_integrations`, `trades`, `mt5_deals`, `trade_deal_allocations`, `risk_rules`, `risk_alerts`). All UTC timestamps `DATETIME(3)` (not `TIMESTAMP`), money `DECIMAL(19,4)`, prices `DECIMAL(19,8)`, lot volumes `DECIMAL(12,4)`, `utf8mb4`.
- **Step C:** JPA entities for all 8 tables, `BusinessException` + `GlobalExceptionHandler` (404/409/422), `JacksonConfig` (`BigDecimal`/`BigInteger`/`Long` IDs as JSON strings, `Instant` as ISO-8601 UTC), `application.yml` / `application-dev.yml`, `.env.example`, Testcontainers MySQL 8 + `SchemaValidationIT`.

### Phase 2 Addendum — Auth & Accounts
- **JWT Access Token:** 2 hours expiry for the MVP (document "no refresh token" in `README.md` known limitations).
- **Timezone Validation:** Validate `timezone` with `ZoneId.of()` on account create/update.
- **Dual SecurityFilterChain:** `@Order(1)` matches `/api/v1/mt5/sync/**` (EA token only); `@Order(2)` matches everything else (JWT). Neither auth filter may be a `@Component` bean.

### Phase 3 Addendum — MT5 Sync MVP
- **Row Locking:** Lock the `trading_accounts` row (`PESSIMISTIC_WRITE`) during ingest so ingest serializes with normalization.
- **Deduplication:** Pre-select existing `external_deal_ticket` values for the batch and insert only new ones (never catch-and-continue).
- **`account_mode` Sync:** EA sends `ACCOUNT_MARGIN_MODE` in both heartbeat and sync batch; backend updates `trading_accounts.account_mode` from it.
- **Post-Commit Trigger:** Commit raw deals first and return `200`, then publish the normalization event (`accountId`, `affectedPositionIds`).

### Phase 4 — Normalization, Analytics, Risk & Digest (Order: 1 → 2 → 3 → 4 → 5)
1. **Pipeline & Transactions:** Ingest commits raw deals → publishes event → `AFTER_COMMIT` + `REQUIRES_NEW` listener wrapped in `try/catch` per account; takes `PESSIMISTIC_WRITE` on `trading_accounts`. Add `POST /api/v1/accounts/{id}/trades/recompute` (JWT, `userId`-scoped, 404 on foreign accounts).
2. **`TradeNormalizationService`:** Pure recompute per `(account, position_id)` from ALL trading deals (`is_trading_deal = true`). Upsert by `(trading_account_id, mt5_position_id, leg_no)` — never delete/recreate, never overwrite journal columns or `initial_risk_amount`, enforce `@Version`. Branch on `account_mode` (`HEDGING` = 1 leg; `NETTING` = split at `INOUT` via `trade_deal_allocations`, or mark `INCOMPLETE` if `account_mode` is `NULL` / uncomputable). Missing `IN` deal → `INCOMPLETE`. `realized_net_pnl = sum(profit + commission + swap + fee)`. Trade endpoints: list (filters + paging), detail (with deal breakdown), `PATCH` journal fields (`userId` ownership + `@Version` → `409` on conflict).
3. **`AnalyticsService` (`BigDecimal` only):** Win rate, profit factor, expectancy, net PnL, max drawdown %, equity curve over `CLOSED` trades only (`INCOMPLETE` excluded and counted separately). `BALANCE` deals excluded from win rate / profit factor, included as cash flows in equity curve & drawdown.
4. **Risk Engine:** Evaluate `MAX_DAILY_LOSS_AMT`, `MAX_DAILY_LOSS_PCT`, `MAX_CONSECUTIVE_LOSSES` only. Account-local day via `trading_accounts.timezone`; PCT relative to start-of-day balance. `period_key`: `"DAILY:{yyyy-MM-dd}"` or `"STREAK:{firstLosingTradeId}"`. Unique `(risk_rule_id, alert_type, period_key)`. `warning_ratio` → `WARNING`, `threshold` → `CRITICAL`. Save `RiskAlert` FIRST in its own transaction before digest/webhook.
5. **Digest & Webhook:** `DigestGenerator` interface (`TemplateDigestGenerator` shipped first; optional LLM implementation switched via `app.ai.digest=template|llm` with read-only `TradingDataTools`, server-bound `accountId`, untrusted framing for comments/notes, fallback to template). `WebhookNotifierService`: Discord URL from env, `@Async`, timeout, max 3 retries with backoff, `"allowed_mentions": {"parse": []}`, updates `delivery_status` / `delivery_attempts`.

### Phase 5 Cuts (Apply From Day 1)
- Accounts managed via a modal inside **MT5 Connections** (no separate full page required initially).
- **Risk Monitor:** alert feed + rule toggle first.
- **Journal Edit:** 3 fields (confirm exact 3 fields with user before implementing Phase 5).
- **Charts:** one chart only (**Equity Curve**).
- **Money Types:** convert money strings to `number` **only** inside the API client / chart adapter right before passing data to Recharts.

### Phase 6 Rule — Continuous Docs & Hardening
- Finish each phase by updating its related doc (~10 min per phase).
- `docs/security/threat-model.md` is the Q2 threat matrix rewritten as structured prose.
