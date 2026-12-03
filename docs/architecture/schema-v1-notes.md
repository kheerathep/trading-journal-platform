# Phase 1 — V1 Schema & Persistence Architecture Notes

## 1. Core Data Types & Precision Rules
- **UTC Timestamps:** All database timestamp columns use `DATETIME(3)` (never `TIMESTAMP`, avoiding MySQL 2038 range limits and implicit session timezone conversions). JVM, JDBC (`connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`), Hibernate (`hibernate.jdbc.time_zone=UTC`), and Jackson all enforce UTC.
- **Monetary Amounts:** `DECIMAL(19, 4)` mapped to `java.math.BigDecimal`.
- **Execution Prices:** `DECIMAL(19, 8)` mapped to `java.math.BigDecimal`.
- **Lot Volumes:** `DECIMAL(12, 4)` mapped to `java.math.BigDecimal`.
- **UUID Primary & Foreign Keys:** `CHAR(36)` mapped via `@JdbcTypeCode(SqlTypes.CHAR)` to `String` (never `BINARY(16)`).
- **Enums:** Stored as `VARCHAR` in MySQL and mapped with `@Enumerated(EnumType.STRING)` + `@JdbcTypeCode(SqlTypes.VARCHAR)` for Hibernate 6 schema validation compatibility.
- **Unsigned 64-bit MT5 Identifiers (`ulong`):** `external_deal_ticket`, `external_order_ticket`, `external_position_id`, `magic_number`, `mt5_position_id`, and `last_synced_deal_ticket` use `BIGINT UNSIGNED` in MySQL and `BigInteger` in Java via `UnsignedBigIntJdbcType` (`0 .. 18,446,744,073,709,551,615` without signed `long` overflow).
- **JSON Serialization (`JacksonConfig`):** `BigDecimal`, `BigInteger`, and `Long` serialize as plain JSON strings; `Instant` serializes as ISO-8601 UTC.

## 2. Table Summary (8 Tables)
1. `users` — Web users with `status` (`ACTIVE` | `DISABLED`).
2. `trading_accounts` — Supports `MT5_SYNC` and `MANUAL` accounts; nullable `mt5_server` / `mt5_login_hash` (HMAC-SHA256 + pepper) with `UNIQUE(user_id, mt5_server, mt5_login_hash)`; `timezone` for daily risk cutover; `account_mode` (`HEDGING` | `NETTING`) populated solely by the EA (`ACCOUNT_MARGIN_MODE`).
3. `mt5_integrations` — 1:1 per `trading_accounts` (`UNIQUE(trading_account_id)`), SHA-256 `token_hash`, sync cursor (`last_synced_deal_time_msc`, `last_synced_deal_ticket`), heartbeat & error telemetry.
4. `trades` — Normalized logical trades keyed by `UNIQUE(trading_account_id, mt5_position_id, leg_no)` with `@Version` optimistic locking; separates recomputed PnL columns from user-owned journal columns.
5. `mt5_deals` — Immutable raw deal evidence (`@Immutable`), deduplicated by `UNIQUE(trading_account_id, external_deal_ticket)`, indexed by `(trading_account_id, external_position_id)` and `(trading_account_id, deal_time_utc)`.
6. `trade_deal_allocations` — Maps 1 deal across 1 or 2 trade legs (`ENTRY` | `EXIT`) for Hedging and Netting reversals (`UNIQUE(trade_id, deal_id, role)`).
7. `risk_rules` — Per-account risk thresholds and `warning_ratio`; `notify_channels` stores channel names only (never secret webhook URLs).
8. `risk_alerts` — Idempotent alert log guarded by `UNIQUE(risk_rule_id, alert_type, period_key)` with delivery tracking (`delivery_status`, `delivery_attempts`).
