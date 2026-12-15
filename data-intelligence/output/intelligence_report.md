# Meridian Ledger — Gold Data Intelligence Report

- **Generated (UTC):** `2026-12-15T15:30:43Z`
- **Source Dataset:** `data-intelligence/sample_data/sample_gold_trades.csv`
- **Account(s):** Meridian Quant Demo (USD)
- **Coverage Window (UTC):** `2026-10-30T08:00:00Z` → `2026-12-11T16:37:00Z`
- **Analytics Engines:** SQL=`stdlib`, DataFrame=`stdlib`, Monte Carlo=`stdlib`, Charts=`skipped` (Python `3.15.2`)

## 1. Executive Quantitative Scorecard

| Metric | Value |
|---|---:|
| Closed Trades (W / L / BE) | 84 (48 / 36 / 0) |
| Net Realized PnL | **$3,951.99** |
| Gross Profit / Gross Loss | $9,651.79 / -$5,699.80 |
| Win Rate | 57.14% |
| Profit Factor | 1.69 |
| Payoff Ratio (Avg Win / Avg Loss) | 1.27 |
| Expectancy per Trade | $47.05 |
| Kelly % / Half-Kelly % | 23.40% / 11.70% |
| Trade Sharpe / Trade Sortino | 0.24 / 0.39 |
| Total Cost / Cost Drag % | $126.13 / 1.31% |
| Max Historical Drawdown | $1,236.66 (9.69%) |
| Recovery Factor | 3.20 |
| Max Win / Loss Streaks | 5 / 6 |
| Average R-Multiple | 0.42R |

## 2. Schema & Data Quality Audit

| Check | Result |
|---|---|
| 33-Column Gold Contract | PASS (33/33 columns, exact order: `True`) |
| Total Rows / Closed Trades / Non-Closed | 84 / 84 / 0 |
| Status Breakdown | `{"CLOSED": 84}` |
| Duplicate `trade_id` Count | 0 |
| Null Timestamps (`opened_at_utc` / `closed_at_utc`) | 0 / 0 |
| Journal Tag Completeness (Closed Trades) | 71/84 (84.5%) |

## 3. Multi-Dimensional Performance Attribution

### By Trading Session

| Session | Trades | Win Rate | Net PnL | Profit Factor | Expectancy | Total Cost | Avg Hold (min) |
|---|---:|---:|---:|---:|---:|---:|---:|
| `ASIA` | 19 | 21.1% | -$2,389.82 | 0.12 | -$125.78 | $35.61 | 25.1 |
| `LONDON` | 29 | 82.8% | $4,829.00 | 9.83 | $166.52 | $39.81 | 100.3 |
| `LONDON_NY_OVERLAP` | 19 | 68.4% | $2,234.92 | 4.12 | $117.63 | $22.44 | 711.5 |
| `NEW_YORK` | 9 | 55.6% | $374.73 | 1.81 | $41.64 | $9.95 | 30.3 |
| `OFF_HOURS` | 8 | 25.0% | -$1,096.84 | 0.13 | -$137.10 | $18.32 | 32.6 |

### By Symbol

| Symbol | Trades | Win Rate | Net PnL | Profit Factor | Expectancy | Total Cost | Avg Hold (min) |
|---|---:|---:|---:|---:|---:|---:|---:|
| `USDJPY` | 15 | 66.7% | $1,678.90 | 3.72 | $111.93 | $18.23 | 336.2 |
| `EURUSD` | 18 | 66.7% | $1,331.83 | 2.32 | $73.99 | $30.82 | 507.7 |
| `GBPUSD` | 16 | 62.5% | $1,119.94 | 2.36 | $70.00 | $24.85 | 64.9 |
| `US100` | 15 | 53.3% | $263.68 | 1.22 | $17.58 | $19.52 | 70.4 |
| `XAUUSD` | 20 | 40.0% | -$442.36 | 0.79 | -$22.12 | $32.71 | 58.0 |

### By Strategy Tag

| Strategy | Trades | Win Rate | Net PnL | Profit Factor | Expectancy | Total Cost | Avg Hold (min) |
|---|---:|---:|---:|---:|---:|---:|---:|
| `Liquidity Sweep` | 24 | 70.8% | $3,010.62 | 4.80 | $125.44 | $27.12 | 410.0 |
| `VWAP Pullback` | 10 | 80.0% | $1,605.68 | 7.79 | $160.57 | $12.30 | 465.4 |
| `UNTAGGED` | 13 | 76.9% | $1,471.50 | 4.76 | $113.19 | $13.72 | 86.8 |
| `London Breakout` | 11 | 63.6% | $1,154.39 | 3.68 | $104.94 | $19.13 | 100.5 |
| `Mean Reversion` | 2 | 50.0% | $59.23 | 1.54 | $29.62 | $2.53 | 34.0 |
| `FOMO Chase` | 24 | 20.8% | -$3,349.43 | 0.10 | -$139.56 | $51.34 | 26.8 |

### By Emotion Tag

| Emotion | Trades | Win Rate | Net PnL | Profit Factor | Expectancy | Total Cost | Avg Hold (min) |
|---|---:|---:|---:|---:|---:|---:|---:|
| `Calm` | 21 | 81.0% | $3,187.43 | 8.22 | $151.78 | $22.30 | 91.2 |
| `Focused` | 21 | 71.4% | $2,813.99 | 5.23 | $134.00 | $25.62 | 646.9 |
| `UNTAGGED` | 13 | 76.9% | $1,471.50 | 4.76 | $113.19 | $13.72 | 86.8 |
| `Impatient` | 5 | 40.0% | -$8.61 | 0.98 | -$1.72 | $13.51 | 31.4 |
| `Tilted` | 2 | 0.0% | -$864.78 | 0.00 | -$432.39 | $17.78 | 10.0 |
| `Anxious` | 22 | 18.2% | -$2,647.54 | 0.11 | -$120.34 | $33.21 | 28.8 |

### By Holding Duration Bucket

| Holding Bucket | Trades | Win Rate | Net PnL | Profit Factor | Expectancy | Total Cost | Avg Hold (min) |
|---|---:|---:|---:|---:|---:|---:|---:|
| `SCALP_LT_15M` | 8 | 37.5% | -$1,016.63 | 0.27 | -$127.08 | $24.57 | 11.4 |
| `INTRADAY_15M_2H` | 54 | 46.3% | $730.49 | 1.18 | $13.53 | $74.99 | 49.3 |
| `SESSION_2H_24H` | 19 | 89.5% | $3,455.28 | 19.21 | $181.86 | $20.64 | 145.3 |
| `SWING_GT_24H` | 3 | 100.0% | $782.85 | N/A | $260.95 | $5.94 | 3975.0 |

### Behavioral Cohort Matrix (Top Strategy × Emotion Pairs)

| Strategy | Emotion | Trades | Win Rate | Net PnL | Expectancy |
|---|---|---:|---:|---:|---:|
| `Liquidity Sweep` | `Calm` | 12 | 83.3% | $1,923.30 | $160.28 |
| `UNTAGGED` | `UNTAGGED` | 13 | 76.9% | $1,471.50 | $113.19 |
| `Liquidity Sweep` | `Focused` | 10 | 70.0% | $1,319.46 | $131.95 |
| `VWAP Pullback` | `Calm` | 5 | 100.0% | $1,136.68 | $227.34 |
| `London Breakout` | `Focused` | 6 | 66.7% | $735.69 | $122.62 |
| `VWAP Pullback` | `Focused` | 4 | 75.0% | $590.32 | $147.58 |
| `London Breakout` | `Impatient` | 1 | 100.0% | $291.25 | $291.25 |
| `Mean Reversion` | `Focused` | 1 | 100.0% | $168.52 | $168.52 |
| `London Breakout` | `Calm` | 4 | 50.0% | $127.45 | $31.86 |
| `FOMO Chase` | `Impatient` | 1 | 100.0% | $53.60 | $53.60 |
| `Mean Reversion` | `Anxious` | 1 | 0.0% | -$109.29 | -$109.29 |
| `VWAP Pullback` | `Impatient` | 1 | 0.0% | -$121.32 | -$121.32 |

## 4. Behavioral Anomaly Audit

| Anomaly Pattern | Flagged Count | Share / Threshold | Flagged Net PnL | Baseline / Comparison |
|---|---:|---|---:|---|
| **Revenge Trading** (latest prior closed, ≤15m after loss) | 6 | 7.1% of closed | -$1,334.65 | Non-revenge: $5,286.64 (WR 16.67% vs 60.26%) |
| **Lot-Size Spikes** (Per-symbol Z ≥ 2.0, min n=6) | 4 | 4.8% of closed | -$1,038.89 | Non-spike: $4,990.88 (WR 25.00%) |
| **Overtrading Days** (> max(4, 2× median), local TZ) | 2 day(s) | > 4.0 trades/day (median 2.0, 31 active days) | -$1,731.65 | Flagged local dates: `2026-12-04` (8), `2026-11-19` (7) |

#### Top Flagged Revenge Trades

| Trade ID | Symbol | Opened (UTC) | Mins After Loss | Prior PnL | Trade PnL |
|---|---|---|---:|---:|---:|
| `76f2dbfe-cd29-436f-a222-82e174daaebf` | `EURUSD` | `2026-11-19T03:01:00Z` | 4.00 | -$119.27 | -$435.00 |
| `715629ee-e893-4e3d-b354-ea6f61607459` | `US100` | `2026-12-04T04:00:00Z` | 6.00 | -$110.56 | -$429.78 |
| `ff9ab5c2-9f04-4aed-b552-332702627f73` | `XAUUSD` | `2026-11-05T02:11:00Z` | 7.00 | -$120.10 | -$196.11 |
| `3f4b1a70-c074-418e-825a-609f7337c599` | `XAUUSD` | `2026-11-19T04:36:00Z` | 10.00 | -$131.12 | -$171.48 |
| `9e87e04c-a208-4977-a9f2-533683f4a9a9` | `EURUSD` | `2026-11-17T13:08:00Z` | 5.00 | -$126.12 | -$155.88 |

#### Top Flagged Lot-Size Spikes

| Trade ID | Symbol | Opened (UTC) | Opened Vol | Symbol Mean Vol | Z-Score | Trade PnL |
|---|---|---|---:|---:|---:|---:|
| `dd56cc94-3c9a-414c-ae0c-aeb5ecfedb99` | `XAUUSD` | `2026-11-10T21:45:00Z` | 1.4000 | 0.2200 | 4.21 | -$465.36 |
| `76f2dbfe-cd29-436f-a222-82e174daaebf` | `EURUSD` | `2026-11-19T03:01:00Z` | 1.5000 | 0.2322 | 3.99 | -$435.00 |
| `d6d7b3b8-3309-4d35-bf4d-f561f319c125` | `GBPUSD` | `2026-11-25T08:05:00Z` | 1.2500 | 0.2219 | 3.72 | $291.25 |
| `715629ee-e893-4e3d-b354-ea6f61607459` | `US100` | `2026-12-04T04:00:00Z` | 1.3000 | 0.2313 | 3.59 | -$429.78 |

## 5. Bootstrap Monte Carlo Equity & Drawdown Simulation

Simulated **1,000** independent paths of **100** trades sampled with replacement from **84** closed trades (starting equity **$10,000.00**, seed `42`, engine `stdlib`).

| Percentile / Risk Metric | Projected Value |
|---|---:|
| P5 Terminal Equity (Downside Tail) | $11,567.91 |
| P25 Terminal Equity | $13,505.12 |
| **P50 Median Terminal Equity** | **$14,801.42** |
| P75 Terminal Equity | $16,086.99 |
| P95 Terminal Equity (Upside Tail) | $17,906.35 |
| Mean Terminal Equity | $14,800.54 |
| Median Max Drawdown | 8.09% ($1,035.79) |
| P95 Max Drawdown | 16.32% ($1,948.88) |
| Probability of ≥ 10% Drawdown | 31.40% |
| Probability of ≥ 20% Drawdown | 2.40% |
| Probability of Profitable Terminal Equity | 99.20% |
| Probability of Account Ruin (Equity ≤ 0) | 0.00% |

## 6. Actionable Insights & Risk Recommendations

- **Session Edge Concentration:** `LONDON` leads performance at **$4,829.00** (82.8% win rate across 29 trades), whereas `ASIA` is the weakest session at **-$2,389.82** (21.1% win rate).
- **Instrument Attribution:** `USDJPY` contributed **$1,678.90** (15 trades), while `XAUUSD` dragged performance by **-$442.36**.
- **Revenge Trading Leak (<= 15m post-loss):** 6 flagged trades (7.1% of closed trades) cost **-$1,334.65** (win rate 16.67% vs 60.26% on disciplined entries). Enforcing a mandatory 15-minute cooldown after every stop-out directly protects expectancy.
- **Position-Sizing Discipline (Z ≥ 2.0):** 4 lot-size spikes produced **-$1,038.89** (25.00% win rate). Capping per-trade risk near Half-Kelly (11.70%) reduces left-tail drawdown variance.
- **Execution Cost Drag:** Commissions, swaps, and fees totaled **$126.13**, consuming **1.31%** of gross profit.
- **Journal Tag Coverage:** 84.5% of closed trades carry strategy/emotion metadata; tagging remaining untagged setups improves behavioral attribution.
- **Monte Carlo Risk Posture (1,000 × 100-trade bootstrap):** Median terminal equity projects to **$14,801.42** (99.2% profitable paths) with a **2.4%** probability of experiencing a ≥20% drawdown (P95 Max DD: 16.3%).

## 7. Visualizations

- _matplotlib is not installed in this Python environment; skipped PNG rendering._
