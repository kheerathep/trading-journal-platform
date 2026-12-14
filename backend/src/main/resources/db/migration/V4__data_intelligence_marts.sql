-- ============================================================================
-- V4__data_intelligence_marts.sql
-- Trading Journal Platform — Gold Analytics Marts & Data Quality Monitoring
-- Conventions (MySQL 8, UTC, utf8mb4_unicode_ci):
--   * All UTC timestamps: DATETIME(3)
--   * Money: DECIMAL(19, 4)
--   * Lot volumes & R-multiples: DECIMAL(12, 4)
--   * Percentages / scores: DECIMAL(7, 4) / DECIMAL(5, 2)
--   * UUID primary & foreign keys: CHAR(36)
--   * Views are strictly MySQL 8 ONLY_FULL_GROUP_BY-safe
-- ============================================================================

CREATE TABLE fact_daily_trading_metrics (
    id                    CHAR(36)       NOT NULL,
    trading_account_id    CHAR(36)       NOT NULL,
    trade_date_local      DATE           NOT NULL,
    closed_trade_count    INT            NOT NULL DEFAULT 0,
    winning_trades        INT            NOT NULL DEFAULT 0,
    losing_trades         INT            NOT NULL DEFAULT 0,
    breakeven_trades      INT            NOT NULL DEFAULT 0,
    gross_profit          DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    gross_loss_abs        DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    net_pnl               DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    commission_total      DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    swap_total            DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    fee_total             DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    total_volume          DECIMAL(12, 4) NOT NULL DEFAULT 0.0000,
    avg_holding_seconds   BIGINT         NOT NULL DEFAULT 0,
    avg_r_multiple        DECIMAL(12, 4) NULL,
    tagged_trade_count    INT            NOT NULL DEFAULT 0,
    revenge_trade_count   INT            NOT NULL DEFAULT 0,
    lot_spike_trade_count INT            NOT NULL DEFAULT 0,
    refreshed_at_utc      DATETIME(3)    NOT NULL,
    CONSTRAINT pk_fact_daily_trading_metrics PRIMARY KEY (id),
    CONSTRAINT fk_fact_daily_account FOREIGN KEY (trading_account_id) REFERENCES trading_accounts (id) ON DELETE RESTRICT,
    CONSTRAINT uk_fact_daily_account_date UNIQUE (trading_account_id, trade_date_local),
    INDEX idx_fact_daily_account_date (trading_account_id, trade_date_local)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE data_quality_snapshots (
    id                        CHAR(36)       NOT NULL,
    trading_account_id        CHAR(36)       NOT NULL,
    bronze_deal_count         INT            NOT NULL DEFAULT 0,
    silver_trade_count        INT            NOT NULL DEFAULT 0,
    gold_daily_row_count      INT            NOT NULL DEFAULT 0,
    unallocated_trading_deals INT            NOT NULL DEFAULT 0,
    incomplete_trade_count    INT            NOT NULL DEFAULT 0,
    bronze_net_pnl            DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    silver_net_pnl            DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    reconciliation_diff       DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    reconciliation_passed     BOOLEAN        NOT NULL DEFAULT TRUE,
    journal_completeness_pct  DECIMAL(7, 4)  NOT NULL DEFAULT 0.0000,
    ingestion_lag_seconds     BIGINT         NULL,
    overall_quality_score     DECIMAL(5, 2)  NOT NULL DEFAULT 0.00,
    evaluated_at_utc          DATETIME(3)    NOT NULL,
    CONSTRAINT pk_data_quality_snapshots PRIMARY KEY (id),
    CONSTRAINT fk_dq_snapshot_account FOREIGN KEY (trading_account_id) REFERENCES trading_accounts (id) ON DELETE RESTRICT,
    INDEX idx_dq_account_evaluated (trading_account_id, evaluated_at_utc)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ----------------------------------------------------------------------------
-- Gold Semantic Layer Views (MySQL 8 ONLY_FULL_GROUP_BY-safe)
-- ----------------------------------------------------------------------------

CREATE OR REPLACE VIEW vw_gold_trade_fact AS
SELECT
    t.id                                                                            AS trade_id,
    t.trading_account_id                                                            AS trading_account_id,
    a.user_id                                                                       AS user_id,
    a.account_name                                                                  AS account_name,
    a.currency                                                                      AS currency,
    a.timezone                                                                      AS timezone,
    t.symbol                                                                        AS symbol,
    t.direction                                                                     AS direction,
    t.status                                                                        AS status,
    t.opened_at_utc                                                                 AS opened_at_utc,
    t.closed_at_utc                                                                 AS closed_at_utc,
    t.opened_volume                                                                 AS opened_volume,
    t.closed_volume                                                                 AS closed_volume,
    t.avg_entry_price                                                               AS avg_entry_price,
    t.avg_exit_price                                                                AS avg_exit_price,
    t.realized_gross_pnl                                                            AS realized_gross_pnl,
    t.commission_total                                                              AS commission_total,
    t.swap_total                                                                    AS swap_total,
    t.fee_total                                                                     AS fee_total,
    t.realized_net_pnl                                                              AS realized_net_pnl,
    t.initial_risk_amount                                                           AS initial_risk_amount,
    t.r_multiple                                                                    AS r_multiple,
    t.strategy_tag                                                                  AS strategy_tag,
    t.emotion_tag                                                                   AS emotion_tag,
    t.mistake_tags                                                                  AS mistake_tags,
    t.rating                                                                        AS rating,
    CASE
        WHEN HOUR(COALESCE(t.opened_at_utc, t.closed_at_utc)) BETWEEN 0 AND 6   THEN 'ASIA'
        WHEN HOUR(COALESCE(t.opened_at_utc, t.closed_at_utc)) BETWEEN 7 AND 11  THEN 'LONDON'
        WHEN HOUR(COALESCE(t.opened_at_utc, t.closed_at_utc)) BETWEEN 12 AND 15 THEN 'LONDON_NY_OVERLAP'
        WHEN HOUR(COALESCE(t.opened_at_utc, t.closed_at_utc)) BETWEEN 16 AND 20 THEN 'NEW_YORK'
        ELSE 'OFF_HOURS'
    END                                                                             AS trading_session,
    HOUR(COALESCE(t.opened_at_utc, t.closed_at_utc))                                AS open_hour_utc,
    WEEKDAY(COALESCE(t.opened_at_utc, t.closed_at_utc)) + 1                         AS open_day_of_week,
    CASE
        WHEN t.opened_at_utc IS NOT NULL AND t.closed_at_utc IS NOT NULL
            THEN GREATEST(0, TIMESTAMPDIFF(SECOND, t.opened_at_utc, t.closed_at_utc))
        ELSE NULL
    END                                                                             AS holding_duration_sec,
    CASE
        WHEN t.opened_at_utc IS NULL OR t.closed_at_utc IS NULL
            THEN NULL
        WHEN GREATEST(0, TIMESTAMPDIFF(SECOND, t.opened_at_utc, t.closed_at_utc)) < 900
            THEN 'SCALP_LT_15M'
        WHEN GREATEST(0, TIMESTAMPDIFF(SECOND, t.opened_at_utc, t.closed_at_utc)) < 7200
            THEN 'INTRADAY_15M_2H'
        WHEN GREATEST(0, TIMESTAMPDIFF(SECOND, t.opened_at_utc, t.closed_at_utc)) < 86400
            THEN 'SESSION_2H_24H'
        ELSE 'SWING_GT_24H'
    END                                                                             AS holding_bucket,
    CASE
        WHEN t.realized_net_pnl > 0 THEN 'WIN'
        WHEN t.realized_net_pnl < 0 THEN 'LOSS'
        ELSE 'BREAKEVEN'
    END                                                                             AS outcome,
    ABS(t.commission_total) + ABS(t.swap_total) + ABS(t.fee_total)                  AS total_cost_abs,
    CASE
        WHEN (t.strategy_tag IS NOT NULL AND TRIM(t.strategy_tag) <> '')
          OR (t.emotion_tag IS NOT NULL AND TRIM(t.emotion_tag) <> '')
            THEN 1
        ELSE 0
    END                                                                             AS is_journal_tagged
FROM trades t
INNER JOIN trading_accounts a ON a.id = t.trading_account_id;

CREATE OR REPLACE VIEW vw_gold_session_performance AS
SELECT
    trading_account_id,
    user_id,
    trading_session,
    COUNT(*)                                                                                   AS closed_trade_count,
    CAST(SUM(CASE WHEN outcome = 'WIN' THEN 1 ELSE 0 END) AS SIGNED)                           AS winning_trades,
    CAST(SUM(CASE WHEN outcome = 'LOSS' THEN 1 ELSE 0 END) AS SIGNED)                          AS losing_trades,
    CAST(SUM(CASE WHEN outcome = 'BREAKEVEN' THEN 1 ELSE 0 END) AS SIGNED)                     AS breakeven_trades,
    ROUND(100.0 * SUM(CASE WHEN outcome = 'WIN' THEN 1 ELSE 0 END) / COUNT(*), 4)              AS win_rate_pct,
    COALESCE(SUM(CASE WHEN realized_net_pnl > 0 THEN realized_net_pnl ELSE 0.0000 END), 0.0000) AS gross_profit,
    COALESCE(SUM(CASE WHEN realized_net_pnl < 0 THEN ABS(realized_net_pnl) ELSE 0.0000 END), 0.0000) AS gross_loss_abs,
    COALESCE(SUM(realized_net_pnl), 0.0000)                                                    AS net_pnl,
    COALESCE(SUM(total_cost_abs), 0.0000)                                                      AS total_cost_abs,
    COALESCE(SUM(CASE WHEN closed_volume > 0 THEN closed_volume ELSE opened_volume END), 0.0000) AS total_volume,
    CAST(COALESCE(ROUND(AVG(holding_duration_sec), 0), 0) AS SIGNED)                           AS avg_holding_seconds
FROM vw_gold_trade_fact
WHERE status = 'CLOSED'
GROUP BY trading_account_id, user_id, trading_session;

CREATE OR REPLACE VIEW vw_gold_symbol_performance AS
SELECT
    trading_account_id,
    user_id,
    symbol,
    COUNT(*)                                                                                   AS closed_trade_count,
    CAST(SUM(CASE WHEN outcome = 'WIN' THEN 1 ELSE 0 END) AS SIGNED)                           AS winning_trades,
    CAST(SUM(CASE WHEN outcome = 'LOSS' THEN 1 ELSE 0 END) AS SIGNED)                          AS losing_trades,
    CAST(SUM(CASE WHEN outcome = 'BREAKEVEN' THEN 1 ELSE 0 END) AS SIGNED)                     AS breakeven_trades,
    ROUND(100.0 * SUM(CASE WHEN outcome = 'WIN' THEN 1 ELSE 0 END) / COUNT(*), 4)              AS win_rate_pct,
    COALESCE(SUM(CASE WHEN realized_net_pnl > 0 THEN realized_net_pnl ELSE 0.0000 END), 0.0000) AS gross_profit,
    COALESCE(SUM(CASE WHEN realized_net_pnl < 0 THEN ABS(realized_net_pnl) ELSE 0.0000 END), 0.0000) AS gross_loss_abs,
    COALESCE(SUM(realized_net_pnl), 0.0000)                                                    AS net_pnl,
    COALESCE(SUM(total_cost_abs), 0.0000)                                                      AS total_cost_abs,
    COALESCE(SUM(CASE WHEN closed_volume > 0 THEN closed_volume ELSE opened_volume END), 0.0000) AS total_volume,
    CAST(COALESCE(ROUND(AVG(holding_duration_sec), 0), 0) AS SIGNED)                           AS avg_holding_seconds
FROM vw_gold_trade_fact
WHERE status = 'CLOSED'
GROUP BY trading_account_id, user_id, symbol;
