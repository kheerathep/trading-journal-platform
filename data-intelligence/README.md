# Meridian Ledger — Data Intelligence & Quantitative Analytics Suite

> **End-to-End Medallion Warehouse, Automated Data Quality Observatory, MySQL 8 Analytical SQL, DuckDB BI Engine, and Bootstrap Monte Carlo Risk Simulation**
>
> *ชุดเครื่องมือวิเคราะห์ข้อมูลการเทรดเชิงลึกบนสถาปัตยกรรม Medallion (Bronze -> Silver -> Gold) พร้อมระบบตรวจสอบคุณภาพข้อมูลอัตโนมัติ (Reconciliation & Quality Score), SQL Analytics, และแบบจำลองความเสี่ยง Monte Carlo*

---

## 1. Medallion Architecture Overview

The Trading Journal Platform organizes read-only MetaTrader 5 (MT5) sync data into a three-tier **Medallion Architecture** inside MySQL 8 (`InnoDB`, `utf8mb4_unicode_ci`, UTC `DATETIME(3)`, exact `DECIMAL` money):

```text
+---------------------------+      +------------------------------------+      +-------------------------------------------+
|      BRONZE (Raw)         |      |        SILVER (Conformed)          |      |         GOLD (Analytics & BI)             |
|---------------------------|      |------------------------------------|      |-------------------------------------------|
|  mt5_deals                | ---> |  trades                            | ---> |  fact_daily_trading_metrics (Materialized)|
|  - Immutable EA deal feed |      |  - Reconstructed trade lifecycles  |      |  data_quality_snapshots (Audit history)   |
|  - is_trading_deal flag   |      |  - HEDGING & NETTING support       |      |  vw_gold_trade_fact (34-col SQL / 33 CSV) |
|  - Cashflow separation    |      |  - Strategy, emotion & R-multiple  |      |  vw_gold_session_performance              |
|                           |      |  trade_deal_allocations            |      |  vw_gold_symbol_performance               |
|                           |      |  - Partial-close allocation lineage|      +---------------------+---------------------+
+---------------------------+      +------------------------------------+                            |
                                                                                                     v
                                                                               +-------------------------------------------+
                                                                               |  CONSUMERS                                |
                                                                               |  * Web Hub (/intelligence)                |
                                                                               |  * Authenticated CSV / JSON Export        |
                                                                               |  * MySQL 8 SQL Library (Q1-Q7)            |
                                                                               |  * Python + DuckDB + Monte Carlo CLI      |
                                                                               |  * Jupyter EDA Notebook                   |
                                                                               +-------------------------------------------+
```

### Layer Responsibilities (บทบาทของแต่ละชั้นข้อมูล)

| Layer | MySQL Tables / Views | Purpose |
| :--- | :--- | :--- |
| **Bronze** | `mt5_deals` | Append-only ledger of raw MT5 deals ingested from the read-only Expert Advisor (`POST /api/v1/mt5/sync/batches`). Preserves exact broker timestamps, server UTC offset, ticket IDs, and separates real trading deals (`is_trading_deal = TRUE`) from deposits/withdrawals (`FALSE`). |
| **Silver** | `trades`, `trade_deal_allocations` | Deterministic trade reconstruction handling both `HEDGING` and `NETTING` modes, multi-deal partial closes via `trade_deal_allocations`, and trader-authored journal annotations (`strategy_tag`, `emotion_tag`, `mistake_tags`, `initial_risk_amount`, `r_multiple`, `rating`). |
| **Gold** | `fact_daily_trading_metrics`, `data_quality_snapshots`, `vw_gold_trade_fact`, `vw_gold_session_performance`, `vw_gold_symbol_performance` | Analytics-ready semantic views (`ONLY_FULL_GROUP_BY`-safe) and materialized daily marts rebuilt automatically post-commit (or on demand via `POST /api/v1/intelligence/accounts/{accountId}/refresh`) with behavioral anomaly counts and 4-pillar Data Quality audit scoring. |

### Automated 4-Pillar Data Quality Score (`data_quality_snapshots`)

Every Gold Mart refresh evaluates and persists an auditable quality score (`0.00`–`100.00`):
- **Accuracy (35%):** Bronze-to-Silver realized PnL reconciliation (`|silver_net_pnl - bronze_net_pnl| <= 0.0100`).
- **Lineage (25%):** Zero unallocated trading deals (`mt5_deals LEFT JOIN trade_deal_allocations`) and low incomplete-trade ratio.
- **Completeness (20%):** Percentage of closed trades annotated with a non-empty `strategy_tag` or `emotion_tag`.
- **Freshness (20%):** Ingestion recency based on `ingestion_lag_seconds` since the last MT5 heartbeat/sync.

---

## 2. Directory Structure

```text
data-intelligence/
├── README.md                                  # Architecture, quickstart, and 33-column data dictionary
├── requirements.txt                           # Python analytics stack (pandas, numpy, duckdb, matplotlib)
├── sql/
│   └── medallion_analytics_queries.sql        # 7 MySQL 8 analytical queries (Q1-Q7)
├── scripts/
│   └── run_intelligence_analysis.py           # CLI: DuckDB SQL, anomaly audit, 1,000-path Monte Carlo, PNG charts
├── notebooks/
│   └── trading_intelligence_eda.ipynb         # Interactive exploratory notebook & equity fan chart
├── sample_data/
│   └── sample_gold_trades.csv                 # Deterministic 84-trade offline demo dataset (33 columns)
└── output/                                    # Generated CLI artifacts (JSON summary, Markdown report, PNGs)
```

---

## 3. Quickstart Commands

> **Optional Python setup:** Install the full analytical stack for DuckDB SQL queries, Pandas DataFrames, and Matplotlib PNG charts. (Both the demo seeder and the analysis CLI also work without third-party packages — the seeder is pure Python 3 stdlib and the analysis CLI automatically falls back to stdlib calculations if optional libraries are absent.)
>
> ```bash
> pip install -r data-intelligence/requirements.txt
> ```

### Step 1 — Generate the Offline Sample Gold CSV (84 Trades, Deterministic)

Creates a realistic 45-day dataset across 5 instruments (`XAUUSD`, `EURUSD`, `GBPUSD`, `USDJPY`, `US100`) with embedded session edges, partial closes, revenge trades, lot-size spikes, and overtrading days:

```bash
python3 fixtures/mt5/seed_intelligence_demo.py --export-sample-csv data-intelligence/sample_data/sample_gold_trades.csv
```

### Step 2 — Seed a Live Backend (Localhost or Railway)

Registers/logs in a demo user, creates the MT5 account, syncs batched Bronze deals + heartbeat, patches Silver journal metadata, and triggers a Gold Mart + Data Quality rebuild (never logs passwords, JWTs, or integration tokens):

```bash
python3 fixtures/mt5/seed_intelligence_demo.py --api-base http://localhost:8080
```

> To seed a deployed Railway instance, pass `--api-base https://<your-railway-domain>` and set `DEMO_PASSWORD` via environment variable rather than shell history.

### Step 3 — Run Python + DuckDB + 1,000-Path Monte Carlo CLI

Runs schema & data-quality validation, DuckDB SQL attribution, behavioral anomaly impact (HEDGING-safe latest-prior-closed revenge trading, per-symbol Z-score lot spikes with `n >= 6` global fallback, and local-timezone overtrading days), quantitative risk ratios, and 1,000-path bootstrap Monte Carlo drawdown simulation:

```bash
python3 data-intelligence/scripts/run_intelligence_analysis.py --input data-intelligence/sample_data/sample_gold_trades.csv --out-dir data-intelligence/output
```

**Outputs written to `data-intelligence/output/`:**
- `intelligence_summary.json` — machine-readable KPIs, dimension slices, anomaly impact, and Monte Carlo percentiles
- `intelligence_report.md` — executive Markdown summary ready for reviews or portfolio demos
- `monte_carlo_equity_fan.png` — P5–P95 & P25–P75 equity fan chart + P50 median curve *(when `matplotlib` is installed)*
- `session_attribution.png` — diverging PnL attribution chart by trading session and symbol *(when `matplotlib` is installed)*

### Step 4 — Explore the Interactive Jupyter Notebook

Open [`data-intelligence/notebooks/trading_intelligence_eda.ipynb`](notebooks/trading_intelligence_eda.ipynb) in VS Code, Cursor, or JupyterLab to walk interactively through data quality checks, DuckDB SQL queries, Strategy x Emotion behavioral pivots, and Monte Carlo equity fan visualizations:

```bash
jupyter lab data-intelligence/notebooks/trading_intelligence_eda.ipynb
```

### Step 5 — Run the MySQL 8 Analytical SQL Showcase

Set `@account_id` at the top of [`data-intelligence/sql/medallion_analytics_queries.sql`](sql/medallion_analytics_queries.sql) to any `trading_accounts.id` UUID and run Q1–Q7 directly against MySQL 8:

```bash
mysql -u <db_user> -p <db_name> < data-intelligence/sql/medallion_analytics_queries.sql
```

| Query | Title | SQL Techniques Showcased |
| :--- | :--- | :--- |
| **Q1** | Medallion Layer Reconciliation Audit | Multi-CTE Bronze vs Silver vs Gold audit, `LEFT JOIN` unallocated deal lineage check |
| **Q2** | Trading Session x Symbol Attribution Matrix | `vw_gold_trade_fact` aggregation, Profit Factor, Expectancy, Cost Drag %, `NULLIF` safety |
| **Q3** | Cumulative Equity & Peak-to-Trough Drawdown | `ROW_NUMBER()`, running `SUM() OVER`, running `MAX() OVER` high-water mark, drawdown % |
| **Q4** | Revenge Trading Behavioral Detection | HEDGING-safe latest-prior-closed lookup (`p.closed_at_utc <= c.opened_at_utc`), microsecond-exact `<= 15m` (`0..900,000,000` us) post-loss tilt cohorting |
| **Q5** | Statistical Lot-Size Anomaly Detection | Partitioned `AVG() OVER` & `STDDEV_SAMP() OVER` per-symbol Z-score (`n >= 6` with account-wide fallback, `ROUND(z_score, 4) >= 2.0`) |
| **Q6** | Rolling 7-Trading-Day Expectancy & Win Rate | Named `WINDOW` with `ROWS BETWEEN 6 PRECEDING AND CURRENT ROW` on `fact_daily_trading_metrics` |
| **Q7** | Strategy x Emotion Behavioral Cohort Matrix | Tag normalization (`COALESCE(NULLIF(TRIM(...), ''), 'UNTAGGED')`), Avg R-Multiple & rating |

---

## 4. Analytical Export & `vw_gold_trade_fact` Data Dictionary (33 Columns)

The Gold export endpoint `GET /api/v1/intelligence/accounts/{accountId}/export?format=csv` (or `format=json`) and `sample_gold_trades.csv` emit the exact **33 columns** below from `vw_gold_trade_fact`.

> **Important Semantic Notes (ข้อควรรู้ก่อนนำข้อมูลไปวิเคราะห์):**
> 1. **UTC Timestamps & Fixed-UTC Sessions (No DST Shift):** Every timestamp (`opened_at_utc`, `closed_at_utc`) is strictly UTC (`DATETIME(3)` in MySQL, ISO-8601 UTC in CSV/JSON). `trading_session`, `open_hour_utc`, and `open_day_of_week` are derived from `COALESCE(opened_at_utc, closed_at_utc)` using **fixed UTC hour boundaries that do NOT shift for Daylight Saving Time (DST)** — ensuring deterministic cross-season comparisons (`ค่าเวลาเป็น UTC คงที่ ไม่ปรับตาม Daylight Saving Time`).
> 2. **Filter `status = 'CLOSED'` for Performance Analysis:** Both `vw_gold_trade_fact` and `/export` emit all trade statuses (`OPEN`, `PARTIALLY_CLOSED`, `CLOSED`, `INCOMPLETE`) so data-quality pipelines can audit open, partially closed, or incomplete positions. Always filter `status = 'CLOSED'` before computing win rate, expectancy, drawdown, behavioral cohorts, or Monte Carlo return distributions (`ควรกรองเฉพาะ status = 'CLOSED' ก่อนคำนวณผลตอบแทนและ Drawdown`).
> 3. **SQL View vs Export Column Count:** The MySQL view `vw_gold_trade_fact` includes one additional internal column — `user_id` (`CHAR(36)`) — for server-side ownership/IDOR scoping. It is intentionally omitted from the 33-column CSV/JSON export payload.
> 4. **Decimal Precision & CSV Safety:** All money and volume figures use exact `DECIMAL` / `BigDecimal` plain strings (never binary floats). User-editable and externally supplied text columns (`account_name`, `timezone`, `symbol`, `strategy_tag`, `emotion_tag`, `mistake_tags`) are sanitized against spreadsheet formula injection (CWE-1236) in CSV exports.

| # | Column Name | SQL Type (`vw_gold_trade_fact`) | Export Format (CSV / JSON) | Nullable | Definition & Domain Rules |
| :-: | :--- | :--- | :--- | :-: | :--- |
| 1 | `trade_id` | `CHAR(36)` | UUID string | No | Unique Silver trade identifier (`trades.id`). |
| 2 | `trading_account_id` | `CHAR(36)` | UUID string | No | Owning trading account identifier (`trading_accounts.id`). |
| 3 | `account_name` | `VARCHAR(100)` | String *(CSV-sanitized)* | No | Human-readable account label (e.g., `Meridian Quant Demo`). |
| 4 | `currency` | `CHAR(3)` | ISO-4217 string | No | Account deposit/reporting currency (e.g., `USD`). |
| 5 | `timezone` | `VARCHAR(64)` | IANA TZ string | No | Account local timezone used for daily mart bucketing (e.g., `Asia/Bangkok`, `UTC`). |
| 6 | `symbol` | `VARCHAR(32)` | String | No | Traded instrument symbol (e.g., `XAUUSD`, `EURUSD`, `US100`). |
| 7 | `direction` | `VARCHAR(10)` | Enum string | No | Trade direction: `LONG` or `SHORT`. |
| 8 | `status` | `VARCHAR(20)` | Enum string | No | Lifecycle status: `OPEN`, `PARTIALLY_CLOSED`, `CLOSED`, or `INCOMPLETE`. Filter `status = 'CLOSED'` for return metrics. |
| 9 | `opened_at_utc` | `DATETIME(3)` | ISO-8601 UTC string | Yes | Entry timestamp in UTC (`YYYY-MM-DDTHH:MM:SS.SSSZ`). |
| 10 | `closed_at_utc` | `DATETIME(3)` | ISO-8601 UTC string | Yes | Final exit timestamp in UTC (`NULL` / empty while `OPEN` or `PARTIALLY_CLOSED`). |
| 11 | `opened_volume` | `DECIMAL(12,4)` | Decimal string | No | Total lot volume opened across entry deals. Baseline input for lot-size Z-score anomalies. |
| 12 | `closed_volume` | `DECIMAL(12,4)` | Decimal string | No | Cumulative lot volume closed across exit / partial-close deals. |
| 13 | `avg_entry_price` | `DECIMAL(19,8)` | Decimal string | Yes | Volume-weighted average entry execution price. |
| 14 | `avg_exit_price` | `DECIMAL(19,8)` | Decimal string | Yes | Volume-weighted average exit execution price. |
| 15 | `realized_gross_pnl` | `DECIMAL(19,4)` | Decimal string | No | Realized profit/loss before broker commissions, swaps, and fees. |
| 16 | `commission_total` | `DECIMAL(19,4)` | Decimal string | No | Total broker commission allocated to this trade (typically negative). |
| 17 | `swap_total` | `DECIMAL(19,4)` | Decimal string | No | Total overnight financing/swap allocated to this trade (negative or positive). |
| 18 | `fee_total` | `DECIMAL(19,4)` | Decimal string | No | Total exchange/clearing fees allocated to this trade. |
| 19 | `realized_net_pnl` | `DECIMAL(19,4)` | Decimal string | No | Net realized PnL (`realized_gross_pnl + commission_total + swap_total + fee_total`). Primary metric for equity, expectancy, and Monte Carlo. |
| 20 | `initial_risk_amount` | `DECIMAL(19,4)` | Decimal string | Yes | Trader-defined 1R monetary risk in account currency (optional journal input). |
| 21 | `r_multiple` | `DECIMAL(12,4)` | Decimal string | Yes | Realized reward-to-risk ratio (`realized_net_pnl / initial_risk_amount`) when `initial_risk_amount` is set. |
| 22 | `strategy_tag` | `VARCHAR(100)` | String *(CSV-sanitized)* | Yes | Setup / playbook label (e.g., `London Breakout`, `Liquidity Sweep`). Empty rows normalize to `UNTAGGED` in cohorts. |
| 23 | `emotion_tag` | `VARCHAR(100)` | String *(CSV-sanitized)* | Yes | Psychological state label (e.g., `Calm`, `Focused`, `Anxious`). Empty rows normalize to `UNTAGGED`. |
| 24 | `mistake_tags` | `VARCHAR(500)` | String *(CSV-sanitized)* | Yes | Comma-separated execution mistake labels (e.g., `Late Entry,Oversized`). |
| 25 | `rating` | `INT` | Integer (`1`–`5`) | Yes | Trader self-evaluation score of execution quality (`1` = poor, `5` = textbook). |
| 26 | `trading_session` | `VARCHAR` (derived) | Enum string | No | Fixed-UTC session from `HOUR(COALESCE(opened_at_utc, closed_at_utc))` (no DST shift): `ASIA` (`00–06`), `LONDON` (`07–11`), `LONDON_NY_OVERLAP` (`12–15`), `NEW_YORK` (`16–20`), `OFF_HOURS` (`21–23`). |
| 27 | `open_hour_utc` | `INT` (derived) | Integer (`0`–`23`) | Yes | UTC hour of `COALESCE(opened_at_utc, closed_at_utc)`. |
| 28 | `open_day_of_week` | `INT` (derived) | Integer (`1`–`7`) | Yes | ISO-8601 UTC day of week (`1` = Monday ... `7` = Sunday; MySQL `WEEKDAY(...) + 1`). |
| 29 | `holding_duration_sec` | `BIGINT` (derived) | Integer (seconds) | Yes | Non-negative elapsed duration `GREATEST(0, TIMESTAMPDIFF(SECOND, opened_at_utc, closed_at_utc))`. `NULL` if either timestamp is missing. |
| 30 | `holding_bucket` | `VARCHAR` (derived) | Enum string | Yes | Duration tier: `SCALP_LT_15M` (`< 900s`), `INTRADAY_15M_2H` (`900s–7,199s`), `SESSION_2H_24H` (`7,200s–86,399s`), `SWING_GT_24H` (`>= 86,400s`), or `NULL`/empty when timestamps are missing. |
| 31 | `outcome` | `VARCHAR` (derived) | Enum string | No | Trade result derived from `realized_net_pnl`: `WIN` (`> 0`), `LOSS` (`< 0`), or `BREAKEVEN` (`= 0`). |
| 32 | `total_cost_abs` | `DECIMAL(19,4)` (derived) | Decimal string | No | Absolute execution friction magnitude: `ABS(commission_total) + ABS(swap_total) + ABS(fee_total)`. |
| 33 | `is_journal_tagged` | `INT` (`0` / `1`) | Boolean (`true` / `false`) | No | Completeness indicator: `1` (`true`) when `strategy_tag` or `emotion_tag` is non-blank; `0` (`false`) otherwise. |

---

## 5. Related REST API Endpoints

All endpoints require JWT authentication (`Authorization: Bearer <token>`) and enforce account ownership (foreign `accountId` returns `404`):

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `GET` | `/api/v1/intelligence/accounts/{accountId}/overview?from=...&to=...` | Quant KPIs, 5 dimension slices, 7x24 heatmap, and behavioral anomaly diagnostics |
| `GET` | `/api/v1/intelligence/accounts/{accountId}/data-quality` | Live Bronze/Silver/Gold counts, reconciliation diff, 4-pillar scores, and last 10 snapshots |
| `GET` | `/api/v1/intelligence/accounts/{accountId}/daily-mart?from=YYYY-MM-DD&to=YYYY-MM-DD` | Materialized `fact_daily_trading_metrics` rows for the account |
| `POST` | `/api/v1/intelligence/accounts/{accountId}/refresh` | Rebuilds `fact_daily_trading_metrics` and persists a new `data_quality_snapshots` audit row |
| `GET` | `/api/v1/intelligence/accounts/{accountId}/export?format=csv\|json&from=...&to=...` | Downloads the 33-column Gold analytical dataset (`meridian-gold-trades-YYYY-MM-DD.{csv\|json}`) |
