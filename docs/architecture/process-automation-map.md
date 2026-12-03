# Process Automation Map — As-Is vs To-Be

## 1. As-Is vs To-Be Comparison

| Dimension | As-Is (Manual Spreadsheet Workflow) | To-Be (Trading Journal Platform) |
| :--- | :--- | :--- |
| **Trade Capture** | Trader manually exports MT5 HTML/CSV history after sessions and pastes rows into spreadsheets. | Read-only MQL5 EA (`TradingJournalSync.mq5`) polls on `OnTimer`, persists per-account checkpoints, and posts deduplicated deal batches automatically. |
| **Partial Closes & Costs** | Manual grouping of partial closes, swaps, commissions, and netting reversals introduces floating-point drift and broken PnL formulas. | Pure deterministic recompute per `(account, position_id)` in `BigDecimal` via `trade_deal_allocations`; upserts trades while preserving journal annotations (`@Version` optimistic lock). |
| **Cash Flows & Drawdown** | Broker deposits/withdrawals distort spreadsheet equity curves and drawdown percentages. | `BALANCE` deals are excluded from Win Rate / Profit Factor and applied as peak-adjusted cash flows in `AnalyticsService`, with `AccountBaselineResolver` preventing double-counted initial deposits. |
| **Risk Oversight** | Daily loss breaches and losing streaks are noticed hours late after emotional revenge trading. | Post-commit `RiskRuleEngineService` evaluates `MAX_DAILY_LOSS_AMT`, `MAX_DAILY_LOSS_PCT`, and `MAX_CONSECUTIVE_LOSSES` against each account's IANA timezone, deduplicating alerts by `period_key`. |
| **Alert Delivery & Review** | No automated briefing or centralized review ledger. | Alert commits first, then `RiskDigestAgentService` enriches `ai_summary` and `WebhookNotifierService` dispatches async Discord alerts (with `allowed_mentions` disabled); React Web App surfaces Overview Equity Curve, Trade Detail, Connections, and Risk Monitor. |

---

## 2. To-Be End-to-End Architecture & Automation Pipeline

```mermaid
flowchart LR
    EA["MT5 EA OnTimer (Read-Only, Checkpoint)"] -->|"POST /sync/batches (X-Integration-Token)"| Ingest["Mt5SyncService (PESSIMISTIC_WRITE + Pre-Select Dedupe)"]
    Ingest -->|"COMMIT + DealsIngestedEvent"| Norm["TradeNormalizationEventListener (AFTER_COMMIT + REQUIRES_NEW)"]
    Norm -->|"Pure Recompute + Upsert + Allocations"| Trades[("trades & trade_deal_allocations")]
    Norm -->|"COMMIT + TradesNormalizedEvent"| Risk["RiskEvaluationEventListener (AFTER_COMMIT + REQUIRES_NEW)"]
    Risk -->|"Daily Loss & Streak Rules + period_key Dedupe"| Alerts[("risk_alerts")]
    Risk -->|"COMMIT + RiskAlertCreatedEvent"| Notify["RiskAlertNotificationListener (AFTER_COMMIT)"]
    Notify --> Digest["RiskDigestAgentService (Template / LLM Fallback)"]
    Notify --> Discord["WebhookNotifierService (@Async, Retry x3, No Mentions)"]
    Trades --> WebUI["React Web App (Overview, Trades, Detail, Connections, Risk)"]
    Alerts --> WebUI
```

---

## 3. Key Reliability & Financial Guarantees
- **Transaction Isolation:** Raw ingestion commits and returns `200` first; downstream normalization, risk evaluation, digest generation, and async Discord delivery each run in isolated `AFTER_COMMIT` boundaries wrapped in `try/catch` so external failures never roll back deals, trades, or alerts.
- **Deterministic Recompute:** `TradeNormalizationService` recomputes each affected `(account, position_id)` purely from all raw trading deals (`is_trading_deal = true`), upserts by `(trading_account_id, mt5_position_id, leg_no)`, preserves journal annotations, and enforces `@Version` optimistic locking (`409` on conflict). Out-of-order and overlapping batches produce identical normalized trades.
- **Exact Money & Cash-Flow Separation:** Backend uses `BigDecimal` / MySQL `DECIMAL` exclusively and serializes money and 64-bit unsigned MT5 IDs as JSON strings; frontend formats money via pure string/`BigInt` arithmetic and converts to `number` strictly inside `adaptEquityCurveForChart()` right before Recharts.
