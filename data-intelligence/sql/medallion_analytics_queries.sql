-- ============================================================================
-- medallion_analytics_queries.sql
-- Trading Journal Platform (Meridian Ledger) — MySQL 8 Analytical SQL Showcase
--
-- Target Engine : MySQL 8.0+ (strict ONLY_FULL_GROUP_BY-safe, utf8mb4_unicode_ci)
-- Schema Sources:
--   * backend/src/main/resources/db/migration/V1__init_schema.sql
--   * backend/src/main/resources/db/migration/V4__data_intelligence_marts.sql
--
-- Conventions:
--   * All timestamps are stored in UTC (DATETIME(3)).
--   * Monetary figures use DECIMAL(19, 4); lot volumes & R-multiples use DECIMAL(12, 4).
--   * Fixed-UTC trading_session buckets do NOT shift for Daylight Saving Time (DST).
--   * Closed-trade performance queries always filter status = 'CLOSED'.
--
-- Usage:
--   1. Replace <YOUR_TRADING_ACCOUNT_ID> below with a real trading_accounts.id UUID.
--   2. Run the entire file or execute any individual Q1–Q7 query in MySQL 8 CLI / DataGrip:
--        mysql -u <user> -p <database> < data-intelligence/sql/medallion_analytics_queries.sql
-- ============================================================================

SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;
SET @account_id = '<YOUR_TRADING_ACCOUNT_ID>';


-- ============================================================================
-- Q1: Medallion Layer Reconciliation Audit
--     (Bronze `mt5_deals` vs Silver `trades` vs Gold `fact_daily_trading_metrics`)
--
-- Purpose:
--   End-to-end financial & lineage audit across all three Medallion layers:
--   * Bronze: raw immutable MT5 deals (`mt5_deals`), separating trading deals
--             (`is_trading_deal = TRUE`) from deposits/withdrawals (`FALSE`).
--   * Lineage: detects orphaned/unallocated trading deals via `LEFT JOIN trade_deal_allocations`.
--   * Silver: reconstructed trade positions (`trades`), tracking all vs CLOSED
--             vs INCOMPLETE counts and `realized_net_pnl`.
--   * Gold:   materialized daily mart (`fact_daily_trading_metrics`) rollup of CLOSED trades.
--   Matches the backend tolerance (`<= 0.0100`) used in `data_quality_snapshots`.
-- ============================================================================
WITH bronze_layer AS (
    SELECT
        COUNT(*)                                                                                AS bronze_total_deals,
        CAST(COALESCE(SUM(CASE WHEN d.is_trading_deal = TRUE THEN 1 ELSE 0 END), 0) AS SIGNED)  AS bronze_trading_deals,
        CAST(COALESCE(SUM(CASE WHEN d.is_trading_deal = FALSE THEN 1 ELSE 0 END), 0) AS SIGNED) AS bronze_cashflow_deals,
        COALESCE(
            SUM(CASE WHEN d.is_trading_deal = TRUE THEN d.profit + d.commission + d.swap + d.fee ELSE 0.0000 END),
            0.0000
        )                                                                                       AS bronze_net_pnl
    FROM mt5_deals d
    WHERE d.trading_account_id = @account_id
),
unallocated_deals AS (
    SELECT
        COUNT(*) AS unallocated_trading_deals
    FROM mt5_deals d
    LEFT JOIN trade_deal_allocations a
        ON a.deal_id = d.id
    WHERE d.trading_account_id = @account_id
      AND d.is_trading_deal = TRUE
      AND a.id IS NULL
),
silver_layer AS (
    SELECT
        COUNT(*)                                                                               AS silver_total_trades,
        CAST(COALESCE(SUM(CASE WHEN t.status = 'CLOSED' THEN 1 ELSE 0 END), 0) AS SIGNED)      AS silver_closed_trades,
        CAST(COALESCE(SUM(CASE WHEN t.status = 'INCOMPLETE' THEN 1 ELSE 0 END), 0) AS SIGNED)  AS silver_incomplete_trades,
        COALESCE(SUM(t.realized_net_pnl), 0.0000)                                              AS silver_all_net_pnl,
        COALESCE(
            SUM(CASE WHEN t.status = 'CLOSED' THEN t.realized_net_pnl ELSE 0.0000 END),
            0.0000
        )                                                                                      AS silver_closed_net_pnl
    FROM trades t
    WHERE t.trading_account_id = @account_id
),
gold_layer AS (
    SELECT
        COUNT(*)                               AS gold_daily_rows,
        COALESCE(SUM(f.closed_trade_count), 0) AS gold_closed_trades,
        COALESCE(SUM(f.net_pnl), 0.0000)       AS gold_net_pnl
    FROM fact_daily_trading_metrics f
    WHERE f.trading_account_id = @account_id
)
SELECT
    b.bronze_total_deals,
    b.bronze_trading_deals,
    b.bronze_cashflow_deals,
    u.unallocated_trading_deals,
    s.silver_total_trades,
    s.silver_closed_trades,
    s.silver_incomplete_trades,
    g.gold_daily_rows,
    g.gold_closed_trades,
    ROUND(b.bronze_net_pnl, 4)                                   AS bronze_net_pnl,
    ROUND(s.silver_all_net_pnl, 4)                               AS silver_all_net_pnl,
    ROUND(s.silver_closed_net_pnl, 4)                            AS silver_closed_net_pnl,
    ROUND(g.gold_net_pnl, 4)                                     AS gold_net_pnl,
    ROUND(s.silver_all_net_pnl - b.bronze_net_pnl, 4)            AS bronze_to_silver_diff,
    ROUND(g.gold_net_pnl - s.silver_closed_net_pnl, 4)           AS silver_to_gold_diff,
    CASE
        WHEN ABS(s.silver_all_net_pnl - b.bronze_net_pnl) <= 0.0100
         AND ABS(g.gold_net_pnl - s.silver_closed_net_pnl) <= 0.0100
         AND u.unallocated_trading_deals = 0
         AND g.gold_closed_trades = s.silver_closed_trades
            THEN 'PASS'
        ELSE 'FAIL'
    END                                                          AS reconciliation_status
FROM bronze_layer b
CROSS JOIN unallocated_deals u
CROSS JOIN silver_layer s
CROSS JOIN gold_layer g;


-- ============================================================================
-- Q2: Trading Session x Symbol Attribution Matrix
--
-- Purpose:
--   Multi-dimensional profitability attribution over the Gold semantic view
--   `vw_gold_trade_fact` (`status = 'CLOSED'`), highlighting which market
--   sessions (fixed UTC windows) and instruments produce positive edge vs
--   execution cost drag (`total_cost_abs / gross_profit * 100`).
-- ============================================================================
SELECT
    trading_session,
    symbol,
    COUNT(*)                                                                                   AS closed_trades,
    CAST(SUM(CASE WHEN outcome = 'WIN' THEN 1 ELSE 0 END) AS SIGNED)                           AS winning_trades,
    CAST(SUM(CASE WHEN outcome = 'LOSS' THEN 1 ELSE 0 END) AS SIGNED)                          AS losing_trades,
    CAST(SUM(CASE WHEN outcome = 'BREAKEVEN' THEN 1 ELSE 0 END) AS SIGNED)                     AS breakeven_trades,
    ROUND(100.0 * SUM(CASE WHEN outcome = 'WIN' THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 2)   AS win_rate_pct,
    ROUND(SUM(CASE WHEN realized_net_pnl > 0 THEN realized_net_pnl ELSE 0.0000 END), 4)        AS gross_profit,
    ROUND(SUM(CASE WHEN realized_net_pnl < 0 THEN ABS(realized_net_pnl) ELSE 0.0000 END), 4)   AS gross_loss_abs,
    ROUND(SUM(realized_net_pnl), 4)                                                            AS net_pnl,
    ROUND(
        SUM(CASE WHEN realized_net_pnl > 0 THEN realized_net_pnl ELSE 0.0000 END)
        / NULLIF(SUM(CASE WHEN realized_net_pnl < 0 THEN ABS(realized_net_pnl) ELSE 0.0000 END), 0),
        4
    )                                                                                          AS profit_factor,
    ROUND(SUM(realized_net_pnl) / NULLIF(COUNT(*), 0), 4)                                      AS expectancy,
    ROUND(SUM(total_cost_abs), 4)                                                              AS total_cost_abs,
    ROUND(
        100.0 * SUM(total_cost_abs)
        / NULLIF(SUM(CASE WHEN realized_net_pnl > 0 THEN realized_net_pnl ELSE 0.0000 END), 0),
        2
    )                                                                                          AS total_cost_drag_pct,
    CAST(COALESCE(ROUND(AVG(holding_duration_sec), 0), 0) AS SIGNED)                           AS avg_holding_sec,
    ROUND(COALESCE(AVG(holding_duration_sec), 0) / 60.0, 1)                                    AS avg_holding_min
FROM vw_gold_trade_fact
WHERE trading_account_id = @account_id
  AND status = 'CLOSED'
GROUP BY trading_session, symbol
ORDER BY
    FIELD(trading_session, 'ASIA', 'LONDON', 'LONDON_NY_OVERLAP', 'NEW_YORK', 'OFF_HOURS'),
    net_pnl DESC;


-- ============================================================================
-- Q3: Cumulative Equity & Peak-to-Trough Drawdown (Window Functions)
--
-- Purpose:
--   Reconstructs the chronological realized equity curve per closed trade
--   using `SUM(realized_net_pnl) OVER (...)`, tracks the running high-water
--   mark via `MAX(...) OVER (...)` (anchored at `0.0000` PnL / `initial_balance`),
--   and computes exact underwater drawdown amount and drawdown percentage.
-- ============================================================================
WITH ordered_equity AS (
    SELECT
        ROW_NUMBER() OVER (
            ORDER BY f.closed_at_utc ASC, f.trade_id ASC
        )                                                           AS trade_seq,
        f.trade_id,
        f.closed_at_utc,
        f.symbol,
        f.trading_session,
        f.realized_net_pnl,
        a.initial_balance,
        SUM(f.realized_net_pnl) OVER (
            ORDER BY f.closed_at_utc ASC, f.trade_id ASC
            ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
        )                                                           AS cumulative_net_pnl
    FROM vw_gold_trade_fact f
    INNER JOIN trading_accounts a
        ON a.id = f.trading_account_id
    WHERE f.trading_account_id = @account_id
      AND f.status = 'CLOSED'
      AND f.closed_at_utc IS NOT NULL
),
running_peaks AS (
    SELECT
        trade_seq,
        trade_id,
        closed_at_utc,
        symbol,
        trading_session,
        realized_net_pnl,
        cumulative_net_pnl,
        initial_balance + cumulative_net_pnl                        AS running_equity,
        GREATEST(
            0.0000,
            MAX(cumulative_net_pnl) OVER (
                ORDER BY trade_seq ASC
                ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
            )
        )                                                           AS high_water_mark_pnl,
        GREATEST(
            initial_balance,
            MAX(initial_balance + cumulative_net_pnl) OVER (
                ORDER BY trade_seq ASC
                ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
            )
        )                                                           AS high_water_mark_equity
    FROM ordered_equity
)
SELECT
    trade_seq,
    trade_id,
    closed_at_utc,
    symbol,
    trading_session,
    ROUND(realized_net_pnl, 4)                                      AS realized_net_pnl,
    ROUND(cumulative_net_pnl, 4)                                    AS cumulative_net_pnl,
    ROUND(running_equity, 4)                                        AS running_equity,
    ROUND(high_water_mark_pnl, 4)                                   AS high_water_mark_pnl,
    ROUND(high_water_mark_equity, 4)                                AS high_water_mark_equity,
    ROUND(high_water_mark_pnl - cumulative_net_pnl, 4)              AS drawdown_amount,
    CASE
        WHEN high_water_mark_equity > 0
            THEN ROUND(100.0 * (high_water_mark_equity - running_equity) / high_water_mark_equity, 2)
        ELSE NULL
    END                                                             AS drawdown_pct
FROM running_peaks
ORDER BY trade_seq ASC;


-- ============================================================================
-- Q4: Revenge Trading Behavioral Detection in Pure SQL (HEDGING-Safe)
--
-- Purpose:
--   Detects tilt / revenge entries in pure MySQL 8 SQL by matching each closed
--   trade to the most recent prior closed trade (`p.closed_at_utc <= c.opened_at_utc`
--   and `p.trade_id <> c.trade_id`), handling overlapping HEDGING positions identically
--   to `BehavioralAnomalyDetector.java`. Any closed trade with a known `opened_at_utc`
--   entered within `0..900,000,000` microseconds (`<= 15 minutes`, DATETIME(3)-exact)
--   after a losing trade closed is flagged as `REVENGE_TRADE` and benchmarked against
--   the `DISCIPLINED` cohort by Win Rate, Expectancy, Profit Factor, and Avg R.
-- ============================================================================
WITH closed_trades AS (
    SELECT
        trade_id,
        opened_at_utc,
        closed_at_utc,
        outcome,
        realized_net_pnl,
        r_multiple
    FROM vw_gold_trade_fact
    WHERE trading_account_id = @account_id
      AND status = 'CLOSED'
),
matched_prev AS (
    SELECT
        c.trade_id,
        c.opened_at_utc,
        c.closed_at_utc,
        c.outcome,
        c.realized_net_pnl,
        c.r_multiple,
        (
            SELECT p.trade_id
            FROM closed_trades p
            WHERE c.opened_at_utc IS NOT NULL
              AND p.closed_at_utc IS NOT NULL
              AND p.closed_at_utc <= c.opened_at_utc
              AND p.trade_id <> c.trade_id
            ORDER BY p.closed_at_utc DESC, p.opened_at_utc DESC, p.trade_id DESC
            LIMIT 1
        )                                                               AS prev_trade_id
    FROM closed_trades c
),
sequenced_trades AS (
    SELECT
        m.trade_id,
        m.opened_at_utc,
        m.closed_at_utc,
        m.outcome,
        m.realized_net_pnl,
        m.r_multiple,
        p.closed_at_utc                                                 AS prev_closed_at_utc,
        p.realized_net_pnl                                              AS prev_realized_net_pnl
    FROM matched_prev m
    LEFT JOIN closed_trades p
        ON p.trade_id = m.prev_trade_id
),
classified_trades AS (
    SELECT
        trade_id,
        outcome,
        realized_net_pnl,
        r_multiple,
        TIMESTAMPDIFF(MICROSECOND, prev_closed_at_utc, opened_at_utc)   AS usec_since_prev_close,
        CASE
            WHEN opened_at_utc IS NOT NULL
             AND prev_realized_net_pnl < 0
             AND prev_closed_at_utc IS NOT NULL
             AND TIMESTAMPDIFF(MICROSECOND, prev_closed_at_utc, opened_at_utc) BETWEEN 0 AND 900000000
                THEN 'REVENGE_TRADE'
            ELSE 'DISCIPLINED'
        END                                                             AS behavior_cohort
    FROM sequenced_trades
),
cohort_summary AS (
    SELECT
        behavior_cohort,
        COUNT(*)                                                                                   AS trade_count,
        CAST(SUM(CASE WHEN outcome = 'WIN' THEN 1 ELSE 0 END) AS SIGNED)                           AS winning_trades,
        CAST(SUM(CASE WHEN outcome = 'LOSS' THEN 1 ELSE 0 END) AS SIGNED)                          AS losing_trades,
        ROUND(100.0 * SUM(CASE WHEN outcome = 'WIN' THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 2)   AS win_rate_pct,
        ROUND(SUM(realized_net_pnl), 4)                                                            AS total_net_pnl,
        ROUND(SUM(realized_net_pnl) / NULLIF(COUNT(*), 0), 4)                                      AS expectancy,
        ROUND(
            SUM(CASE WHEN realized_net_pnl > 0 THEN realized_net_pnl ELSE 0.0000 END)
            / NULLIF(SUM(CASE WHEN realized_net_pnl < 0 THEN ABS(realized_net_pnl) ELSE 0.0000 END), 0),
            4
        )                                                                                          AS profit_factor,
        ROUND(AVG(r_multiple), 4)                                                                  AS avg_r_multiple,
        ROUND(AVG(CASE WHEN usec_since_prev_close >= 0 THEN usec_since_prev_close / 60000000.0 ELSE NULL END), 2) AS avg_minutes_since_prev_close
    FROM classified_trades
    GROUP BY behavior_cohort
)
SELECT
    behavior_cohort,
    trade_count,
    ROUND(100.0 * trade_count / NULLIF(SUM(trade_count) OVER (), 0), 2) AS share_of_trades_pct,
    winning_trades,
    losing_trades,
    win_rate_pct,
    total_net_pnl,
    expectancy,
    profit_factor,
    avg_r_multiple,
    avg_minutes_since_prev_close
FROM cohort_summary
ORDER BY FIELD(behavior_cohort, 'REVENGE_TRADE', 'DISCIPLINED');


-- ============================================================================
-- Q5: Statistical Lot-Size Anomaly Detection (Window `AVG` & `STDDEV_SAMP`)
--
-- Purpose:
--   Identifies oversized position-sizing anomalies (martingale / emotional size
--   spikes) by computing each trade's per-symbol Z-score:
--       z_score = (opened_volume - baseline_avg_vol) / baseline_std_vol
--   Requires >= 6 closed trades per symbol (Shiffler's bound: max Z = (n-1)/sqrt(n),
--   so n >= 6 is the minimum sample where Z >= 2.0 is attainable), with fallback
--   to the account-wide baseline when `symbol_trade_count < 6 AND account_trade_count >= 6`
--   (matching `BehavioralAnomalyDetector.java`), filtering `ROUND(z_score, 4) >= 2.0`.
-- ============================================================================
WITH lot_baselines AS (
    SELECT
        trade_id,
        opened_at_utc,
        closed_at_utc,
        symbol,
        direction,
        trading_session,
        opened_volume,
        realized_net_pnl,
        strategy_tag,
        emotion_tag,
        COUNT(*) OVER (PARTITION BY symbol)                   AS symbol_trade_count,
        AVG(opened_volume) OVER (PARTITION BY symbol)         AS symbol_avg_vol,
        STDDEV_SAMP(opened_volume) OVER (PARTITION BY symbol) AS symbol_std_vol,
        COUNT(*) OVER ()                                      AS account_trade_count,
        AVG(opened_volume) OVER ()                            AS account_avg_vol,
        STDDEV_SAMP(opened_volume) OVER ()                    AS account_std_vol
    FROM vw_gold_trade_fact
    WHERE trading_account_id = @account_id
      AND status = 'CLOSED'
      AND opened_volume > 0
),
scored_trades AS (
    SELECT
        trade_id,
        opened_at_utc,
        closed_at_utc,
        symbol,
        direction,
        trading_session,
        opened_volume,
        symbol_trade_count,
        account_trade_count,
        CASE
            WHEN symbol_trade_count >= 6 THEN 'SYMBOL'
            WHEN account_trade_count >= 6 THEN 'ACCOUNT_GLOBAL'
            ELSE 'INSUFFICIENT_SAMPLE'
        END                                                   AS baseline_scope,
        CASE
            WHEN symbol_trade_count >= 6 THEN symbol_avg_vol
            WHEN account_trade_count >= 6 THEN account_avg_vol
            ELSE NULL
        END                                                   AS baseline_avg_vol,
        CASE
            WHEN symbol_trade_count >= 6 THEN symbol_std_vol
            WHEN account_trade_count >= 6 THEN account_std_vol
            ELSE NULL
        END                                                   AS baseline_std_vol,
        CASE
            WHEN symbol_trade_count >= 6 AND symbol_std_vol IS NOT NULL AND symbol_std_vol > 0
                THEN (opened_volume - symbol_avg_vol) / symbol_std_vol
            WHEN symbol_trade_count < 6 AND account_trade_count >= 6 AND account_std_vol IS NOT NULL AND account_std_vol > 0
                THEN (opened_volume - account_avg_vol) / account_std_vol
            ELSE NULL
        END                                                   AS z_score,
        realized_net_pnl,
        COALESCE(NULLIF(TRIM(strategy_tag), ''), 'UNTAGGED')  AS strategy_tag,
        COALESCE(NULLIF(TRIM(emotion_tag), ''), 'UNTAGGED')   AS emotion_tag
    FROM lot_baselines
)
SELECT
    trade_id,
    opened_at_utc,
    closed_at_utc,
    symbol,
    direction,
    trading_session,
    ROUND(opened_volume, 4)                                   AS opened_volume,
    symbol_trade_count,
    account_trade_count,
    baseline_scope,
    ROUND(baseline_avg_vol, 4)                                AS baseline_avg_volume,
    ROUND(baseline_std_vol, 4)                                AS baseline_stddev_volume,
    ROUND(z_score, 4)                                         AS z_score,
    ROUND(realized_net_pnl, 4)                                AS realized_net_pnl,
    strategy_tag,
    emotion_tag
FROM scored_trades
WHERE z_score IS NOT NULL
  AND ROUND(z_score, 4) >= 2.0
ORDER BY ROUND(z_score, 4) DESC, closed_at_utc DESC;


-- ============================================================================
-- Q6: Rolling 7-Trading-Day Moving Expectancy & Win Rate
--
-- Purpose:
--   Monitors regime shifts and strategy decay directly over the materialized
--   Gold daily mart (`fact_daily_trading_metrics`) using a trade-weighted
--   7-trading-day window frame (`ROWS BETWEEN 6 PRECEDING AND CURRENT ROW`),
--   alongside rolling behavioral anomaly counts.
-- ============================================================================
WITH rolling_window AS (
    SELECT
        trade_date_local,
        closed_trade_count,
        winning_trades,
        losing_trades,
        net_pnl,
        revenge_trade_count,
        lot_spike_trade_count,
        COUNT(*) OVER w7                   AS window_days_included,
        SUM(closed_trade_count) OVER w7    AS rolling_7d_trades,
        SUM(winning_trades) OVER w7        AS rolling_7d_wins,
        SUM(gross_profit) OVER w7          AS rolling_7d_gross_profit,
        SUM(gross_loss_abs) OVER w7        AS rolling_7d_gross_loss_abs,
        SUM(net_pnl) OVER w7               AS rolling_7d_net_pnl,
        SUM(revenge_trade_count) OVER w7   AS rolling_7d_revenge_trades,
        SUM(lot_spike_trade_count) OVER w7 AS rolling_7d_lot_spikes
    FROM fact_daily_trading_metrics
    WHERE trading_account_id = @account_id
    WINDOW w7 AS (
        ORDER BY trade_date_local ASC
        ROWS BETWEEN 6 PRECEDING AND CURRENT ROW
    )
)
SELECT
    trade_date_local,
    window_days_included,
    closed_trade_count,
    winning_trades,
    losing_trades,
    ROUND(net_pnl, 4)                                                           AS daily_net_pnl,
    ROUND(100.0 * winning_trades / NULLIF(closed_trade_count, 0), 2)            AS daily_win_rate_pct,
    ROUND(net_pnl / NULLIF(closed_trade_count, 0), 4)                           AS daily_expectancy,
    rolling_7d_trades,
    ROUND(rolling_7d_net_pnl, 4)                                                AS rolling_7d_net_pnl,
    ROUND(100.0 * rolling_7d_wins / NULLIF(rolling_7d_trades, 0), 2)            AS rolling_7d_win_rate_pct,
    ROUND(rolling_7d_net_pnl / NULLIF(rolling_7d_trades, 0), 4)                 AS rolling_7d_expectancy,
    ROUND(rolling_7d_gross_profit / NULLIF(rolling_7d_gross_loss_abs, 0), 4)    AS rolling_7d_profit_factor,
    rolling_7d_revenge_trades,
    rolling_7d_lot_spikes
FROM rolling_window
ORDER BY trade_date_local ASC;


-- ============================================================================
-- Q7: Strategy x Emotion Behavioral Cohort Matrix
--
-- Purpose:
--   Cross-tabulates execution discipline by pairing each normalized playbook
--   (`strategy_tag`) with psychological state (`emotion_tag`), exposing how
--   emotional state alters Avg R-Multiple, Win Rate, Expectancy, and Net PnL
--   even within the same trading setup.
-- ============================================================================
WITH normalized_trades AS (
    SELECT
        COALESCE(NULLIF(TRIM(strategy_tag), ''), 'UNTAGGED') AS strategy_cohort,
        COALESCE(NULLIF(TRIM(emotion_tag), ''), 'UNTAGGED')  AS emotion_cohort,
        outcome,
        realized_net_pnl,
        r_multiple,
        rating,
        holding_duration_sec,
        total_cost_abs
    FROM vw_gold_trade_fact
    WHERE trading_account_id = @account_id
      AND status = 'CLOSED'
)
SELECT
    strategy_cohort,
    emotion_cohort,
    COUNT(*)                                                                                   AS closed_trades,
    CAST(SUM(CASE WHEN outcome = 'WIN' THEN 1 ELSE 0 END) AS SIGNED)                           AS winning_trades,
    CAST(SUM(CASE WHEN outcome = 'LOSS' THEN 1 ELSE 0 END) AS SIGNED)                          AS losing_trades,
    ROUND(100.0 * SUM(CASE WHEN outcome = 'WIN' THEN 1 ELSE 0 END) / NULLIF(COUNT(*), 0), 2)   AS win_rate_pct,
    ROUND(SUM(realized_net_pnl), 4)                                                            AS net_pnl,
    ROUND(SUM(realized_net_pnl) / NULLIF(COUNT(*), 0), 4)                                      AS expectancy,
    ROUND(
        SUM(CASE WHEN realized_net_pnl > 0 THEN realized_net_pnl ELSE 0.0000 END)
        / NULLIF(SUM(CASE WHEN realized_net_pnl < 0 THEN ABS(realized_net_pnl) ELSE 0.0000 END), 0),
        4
    )                                                                                          AS profit_factor,
    COUNT(r_multiple)                                                                          AS r_rated_trades,
    ROUND(AVG(r_multiple), 4)                                                                  AS avg_r_multiple,
    ROUND(AVG(rating), 2)                                                                      AS avg_execution_rating,
    ROUND(SUM(total_cost_abs), 4)                                                              AS total_cost_abs,
    CAST(COALESCE(ROUND(AVG(holding_duration_sec), 0), 0) AS SIGNED)                           AS avg_holding_sec
FROM normalized_trades
GROUP BY strategy_cohort, emotion_cohort
ORDER BY net_pnl DESC, closed_trades DESC;
