-- ============================================================================
-- V2__normalize_buddhist_era_timestamps.sql
-- Repair any DATETIME(3) values previously written under a Thai Buddhist Era
-- JVM locale (year >= 2500) back to ISO Gregorian UTC (-543 years).
-- Safe no-op (0 rows affected) on clean Gregorian databases.
-- ============================================================================

UPDATE users
SET created_at = CASE WHEN YEAR(created_at) >= 2500 THEN DATE_SUB(created_at, INTERVAL 543 YEAR) ELSE created_at END,
    updated_at = CASE WHEN YEAR(updated_at) >= 2500 THEN DATE_SUB(updated_at, INTERVAL 543 YEAR) ELSE updated_at END
WHERE YEAR(created_at) >= 2500 OR YEAR(updated_at) >= 2500;

UPDATE trading_accounts
SET created_at = CASE WHEN YEAR(created_at) >= 2500 THEN DATE_SUB(created_at, INTERVAL 543 YEAR) ELSE created_at END,
    updated_at = CASE WHEN YEAR(updated_at) >= 2500 THEN DATE_SUB(updated_at, INTERVAL 543 YEAR) ELSE updated_at END
WHERE YEAR(created_at) >= 2500 OR YEAR(updated_at) >= 2500;

UPDATE mt5_integrations
SET last_heartbeat_at_utc       = CASE WHEN YEAR(last_heartbeat_at_utc) >= 2500 THEN DATE_SUB(last_heartbeat_at_utc, INTERVAL 543 YEAR) ELSE last_heartbeat_at_utc END,
    last_successful_sync_at_utc = CASE WHEN YEAR(last_successful_sync_at_utc) >= 2500 THEN DATE_SUB(last_successful_sync_at_utc, INTERVAL 543 YEAR) ELSE last_successful_sync_at_utc END,
    token_revoked_at_utc        = CASE WHEN YEAR(token_revoked_at_utc) >= 2500 THEN DATE_SUB(token_revoked_at_utc, INTERVAL 543 YEAR) ELSE token_revoked_at_utc END,
    created_at                  = CASE WHEN YEAR(created_at) >= 2500 THEN DATE_SUB(created_at, INTERVAL 543 YEAR) ELSE created_at END,
    updated_at                  = CASE WHEN YEAR(updated_at) >= 2500 THEN DATE_SUB(updated_at, INTERVAL 543 YEAR) ELSE updated_at END
WHERE YEAR(last_heartbeat_at_utc) >= 2500
   OR YEAR(last_successful_sync_at_utc) >= 2500
   OR YEAR(token_revoked_at_utc) >= 2500
   OR YEAR(created_at) >= 2500
   OR YEAR(updated_at) >= 2500;

UPDATE mt5_deals
SET deal_time_utc = CASE WHEN YEAR(deal_time_utc) >= 2500 THEN DATE_SUB(deal_time_utc, INTERVAL 543 YEAR) ELSE deal_time_utc END,
    created_at    = CASE WHEN YEAR(created_at) >= 2500 THEN DATE_SUB(created_at, INTERVAL 543 YEAR) ELSE created_at END
WHERE YEAR(deal_time_utc) >= 2500 OR YEAR(created_at) >= 2500;

UPDATE trades
SET opened_at_utc = CASE WHEN YEAR(opened_at_utc) >= 2500 THEN DATE_SUB(opened_at_utc, INTERVAL 543 YEAR) ELSE opened_at_utc END,
    closed_at_utc = CASE WHEN YEAR(closed_at_utc) >= 2500 THEN DATE_SUB(closed_at_utc, INTERVAL 543 YEAR) ELSE closed_at_utc END,
    created_at    = CASE WHEN YEAR(created_at) >= 2500 THEN DATE_SUB(created_at, INTERVAL 543 YEAR) ELSE created_at END,
    updated_at    = CASE WHEN YEAR(updated_at) >= 2500 THEN DATE_SUB(updated_at, INTERVAL 543 YEAR) ELSE updated_at END
WHERE YEAR(opened_at_utc) >= 2500
   OR YEAR(closed_at_utc) >= 2500
   OR YEAR(created_at) >= 2500
   OR YEAR(updated_at) >= 2500;

UPDATE trade_deal_allocations
SET created_at = DATE_SUB(created_at, INTERVAL 543 YEAR)
WHERE YEAR(created_at) >= 2500;

UPDATE risk_rules
SET created_at = CASE WHEN YEAR(created_at) >= 2500 THEN DATE_SUB(created_at, INTERVAL 543 YEAR) ELSE created_at END,
    updated_at = CASE WHEN YEAR(updated_at) >= 2500 THEN DATE_SUB(updated_at, INTERVAL 543 YEAR) ELSE updated_at END
WHERE YEAR(created_at) >= 2500 OR YEAR(updated_at) >= 2500;

UPDATE risk_alerts
SET triggered_at_utc    = CASE WHEN YEAR(triggered_at_utc) >= 2500 THEN DATE_SUB(triggered_at_utc, INTERVAL 543 YEAR) ELSE triggered_at_utc END,
    acknowledged_at_utc = CASE WHEN YEAR(acknowledged_at_utc) >= 2500 THEN DATE_SUB(acknowledged_at_utc, INTERVAL 543 YEAR) ELSE acknowledged_at_utc END,
    created_at          = CASE WHEN YEAR(created_at) >= 2500 THEN DATE_SUB(created_at, INTERVAL 543 YEAR) ELSE created_at END,
    updated_at          = CASE WHEN YEAR(updated_at) >= 2500 THEN DATE_SUB(updated_at, INTERVAL 543 YEAR) ELSE updated_at END
WHERE YEAR(triggered_at_utc) >= 2500
   OR YEAR(acknowledged_at_utc) >= 2500
   OR YEAR(created_at) >= 2500
   OR YEAR(updated_at) >= 2500;
