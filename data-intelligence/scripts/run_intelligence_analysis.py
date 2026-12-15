#!/usr/bin/env python3
"""Standalone Gold-layer Data Intelligence CLI for Meridian Ledger.

Performs:
  1. 33-column Gold CSV schema & data quality audit
  2. Dimension attribution (Session, Symbol, Strategy, Emotion, Holding Bucket)
     via DuckDB SQL (with automatic pure-Python stdlib fallback)
  3. Behavioral anomaly detection:
       - HEDGING-safe Revenge Trading (re-entry <= 15 min after latest prior closed losing trade)
       - Per-symbol Z-Score Lot-Size Spikes (z >= 2.0, min sample size 6 with global fallback)
       - Overtrading Days (> max(4, 2 * median daily trades), bucketed in account local timezone)
  4. Quantitative performance KPIs using exact Decimal money arithmetic
  5. Reproducible Bootstrap Monte Carlo equity & drawdown simulation
  6. JSON summary, executive Markdown report, and (when matplotlib is installed)
     Ocean Depths PNG visualizations.

Usage:
  python3 data-intelligence/scripts/run_intelligence_analysis.py \
      --input data-intelligence/sample_data/sample_gold_trades.csv \
      --out-dir data-intelligence/output
"""

from __future__ import annotations

import argparse
import csv
import json
import math
import random
import statistics
import sys
from collections import Counter, defaultdict
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from decimal import Decimal, InvalidOperation, ROUND_HALF_UP
from pathlib import Path
from typing import Any
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

# ---------------------------------------------------------------------------
# Optional analytics packages (graceful degradation to Python stdlib)
# ---------------------------------------------------------------------------
try:
    import duckdb  # type: ignore
except ImportError:
    duckdb = None

try:
    import pandas as pd  # type: ignore
except ImportError:
    pd = None

try:
    import numpy as np  # type: ignore
except ImportError:
    np = None

try:
    import matplotlib  # type: ignore

    matplotlib.use("Agg")
    import matplotlib.pyplot as plt  # type: ignore
except ImportError:
    matplotlib = None
    plt = None


# ---------------------------------------------------------------------------
# Authoritative Gold CSV schema & domain constants
# (Matches DataIntelligenceService.CSV_HEADER 1:1)
# ---------------------------------------------------------------------------
EXPECTED_CSV_COLUMNS: tuple[str, ...] = (
    "trade_id",
    "trading_account_id",
    "account_name",
    "currency",
    "timezone",
    "symbol",
    "direction",
    "status",
    "opened_at_utc",
    "closed_at_utc",
    "opened_volume",
    "closed_volume",
    "avg_entry_price",
    "avg_exit_price",
    "realized_gross_pnl",
    "commission_total",
    "swap_total",
    "fee_total",
    "realized_net_pnl",
    "initial_risk_amount",
    "r_multiple",
    "strategy_tag",
    "emotion_tag",
    "mistake_tags",
    "rating",
    "trading_session",
    "open_hour_utc",
    "open_day_of_week",
    "holding_duration_sec",
    "holding_bucket",
    "outcome",
    "total_cost_abs",
    "is_journal_tagged",
)

SESSION_ORDER: tuple[str, ...] = (
    "ASIA",
    "LONDON",
    "LONDON_NY_OVERLAP",
    "NEW_YORK",
    "OFF_HOURS",
)

HOLDING_BUCKET_ORDER: tuple[str, ...] = (
    "SCALP_LT_15M",
    "INTRADAY_15M_2H",
    "SESSION_2H_24H",
    "SWING_GT_24H",
    "UNKNOWN",
)

# Ocean Depths dark palette (aligned with frontend/src/index.css)
OCEAN_PALETTE: dict[str, str] = {
    "abyss": "#0f1722",
    "hull": "#162130",
    "deck": "#1d2b3d",
    "hairline": "#25364a",
    "harbor": "#1a6f6f",
    "seafoam": "#a8dadc",
    "cream": "#f1faee",
    "mist": "#a6b7c8",
    "slate_muted": "#8599ae",
    "profit": "#34b388",
    "loss": "#df5d67",
    "amber": "#d89b3c",
    "cashflow": "#7fb5d5",
}

D_ZERO = Decimal("0")
D_ONE = Decimal("1")
D_TWO = Decimal("2")
D_HUNDRED = Decimal("100")
D_NEG_HUNDRED = Decimal("-100")
MONEY_QUANT = Decimal("0.0001")
RATIO_QUANT = Decimal("0.00000001")
VAR_QUANT = Decimal("0.000000000001")
SCALE_UNITS = 10_000  # 10^4 fixed-point scale matching DECIMAL(19, 4)

REVENGE_WINDOW_SECONDS = 900  # 15 minutes
LOT_SPIKE_Z_THRESHOLD = 2.0
LOT_SPIKE_Z_THRESHOLD_DEC = Decimal("2.0000")
LOT_SPIKE_MIN_SAMPLE_SIZE = 6
OVERTRADING_MIN_FLOOR = 4.0
UNTAGGED = "UNTAGGED"


# ---------------------------------------------------------------------------
# Data structures
# ---------------------------------------------------------------------------
@dataclass(frozen=True)
class TradeRow:
    trade_id: str
    trading_account_id: str
    account_name: str
    currency: str
    timezone_name: str
    symbol: str
    direction: str
    status: str
    opened_at_utc: datetime | None
    closed_at_utc: datetime | None
    opened_volume: Decimal | None
    closed_volume: Decimal | None
    avg_entry_price: Decimal | None
    avg_exit_price: Decimal | None
    realized_gross_pnl: Decimal
    commission_total: Decimal
    swap_total: Decimal
    fee_total: Decimal
    realized_net_pnl: Decimal
    initial_risk_amount: Decimal | None
    r_multiple: Decimal | None
    strategy_tag: str
    emotion_tag: str
    mistake_tags: str
    rating: int | None
    trading_session: str
    open_hour_utc: int | None
    open_day_of_week: int | None
    holding_duration_sec: int | None
    holding_bucket: str
    outcome: str
    total_cost_abs: Decimal
    is_journal_tagged: bool


# ---------------------------------------------------------------------------
# Exact formatting & parsing helpers
# ---------------------------------------------------------------------------
def quantize_money(value: Decimal) -> Decimal:
    return value.quantize(MONEY_QUANT, rounding=ROUND_HALF_UP)


def money_str(value: Decimal) -> str:
    return format(quantize_money(value), "f")


def money_display(value_str: str, currency: str = "USD") -> str:
    dec = Decimal(value_str)
    sign = "-" if dec < 0 else ""
    prefix = "$" if currency.upper() == "USD" else f"{currency.upper()} "
    return f"{sign}{prefix}{abs(dec):,.2f}"


def round_opt(value: float | None, digits: int = 4) -> float | None:
    if value is None or math.isnan(value) or math.isinf(value):
        return None
    return round(value, digits)


def round_half_up_int(numerator: int, denominator: int) -> int:
    if denominator <= 0:
        return 0
    return int((Decimal(numerator) / Decimal(denominator)).to_integral_value(rounding=ROUND_HALF_UP))


def resolve_zone(tz_name: str | None) -> ZoneInfo | timezone:
    if not tz_name or not tz_name.strip():
        return timezone.utc
    cleaned = tz_name.strip()
    try:
        return ZoneInfo(cleaned)
    except (ZoneInfoNotFoundError, ValueError, KeyError):
        return timezone.utc


def compute_volume_stats_decimal(values: list[Decimal]) -> tuple[Decimal, Decimal]:
    """Exact mirror of BehavioralAnomalyDetector.computeSampleStats."""
    n = len(values)
    mean = (sum(values, D_ZERO) / Decimal(n)).quantize(RATIO_QUANT, rounding=ROUND_HALF_UP)
    sum_sq = sum(((v - mean) * (v - mean) for v in values), D_ZERO)
    variance = (sum_sq / Decimal(n - 1)).quantize(VAR_QUANT, rounding=ROUND_HALF_UP)
    std_dev = variance.sqrt() if variance > D_ZERO else D_ZERO
    return mean, std_dev


def parse_decimal_opt(raw: str | None) -> Decimal | None:
    if raw is None:
        return None
    text = raw.strip()
    if not text:
        return None
    try:
        return Decimal(text)
    except InvalidOperation:
        return None


def parse_decimal_zero(raw: str | None) -> Decimal:
    val = parse_decimal_opt(raw)
    return val if val is not None else D_ZERO


def parse_int_opt(raw: str | None) -> int | None:
    if raw is None:
        return None
    text = raw.strip()
    if not text:
        return None
    try:
        return int(Decimal(text))
    except (InvalidOperation, ValueError):
        return None


def parse_bool(raw: str | None) -> bool:
    if raw is None:
        return False
    return raw.strip().lower() in {"true", "1", "yes", "t"}


def parse_utc_timestamp(raw: str | None) -> datetime | None:
    if raw is None:
        return None
    text = raw.strip()
    if not text:
        return None
    normalized = text[:-1] + "+00:00" if text.endswith(("Z", "z")) else text
    try:
        dt = datetime.fromisoformat(normalized)
    except ValueError:
        for fmt in ("%Y-%m-%d %H:%M:%S.%f", "%Y-%m-%d %H:%M:%S", "%Y-%m-%dT%H:%M:%S"):
            try:
                dt = datetime.strptime(text, fmt)
                break
            except ValueError:
                continue
        else:
            return None
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


def format_utc_iso(dt: datetime | None) -> str | None:
    if dt is None:
        return None
    return dt.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def classify_session(dt: datetime | None) -> str:
    if dt is None:
        return "OFF_HOURS"
    hour = dt.astimezone(timezone.utc).hour
    if hour <= 6:
        return "ASIA"
    if hour <= 11:
        return "LONDON"
    if hour <= 15:
        return "LONDON_NY_OVERLAP"
    if hour <= 20:
        return "NEW_YORK"
    return "OFF_HOURS"


def classify_holding_bucket(holding_sec: int | None) -> str:
    if holding_sec is None:
        return "UNKNOWN"
    sec = max(0, holding_sec)
    if sec < 900:
        return "SCALP_LT_15M"
    if sec < 7200:
        return "INTRADAY_15M_2H"
    if sec < 86400:
        return "SESSION_2H_24H"
    return "SWING_GT_24H"


def normalize_tag(raw: str | None) -> str:
    if raw is None:
        return UNTAGGED
    cleaned = raw.strip()
    return cleaned if cleaned else UNTAGGED


def linear_percentile(sorted_values: list[float], pct: float) -> float:
    """Linear-interpolated percentile matching numpy.percentile(..., method='linear')."""
    if not sorted_values:
        return 0.0
    if len(sorted_values) == 1:
        return float(sorted_values[0])
    pos = (pct / 100.0) * (len(sorted_values) - 1)
    lo = int(math.floor(pos))
    hi = int(math.ceil(pos))
    if lo == hi:
        return float(sorted_values[lo])
    frac = pos - lo
    return float(sorted_values[lo] + frac * (sorted_values[hi] - sorted_values[lo]))


def decimal_to_units(value: Decimal) -> int:
    return int((value * SCALE_UNITS).to_integral_value(rounding=ROUND_HALF_UP))


def units_to_decimal(units: int | float) -> Decimal:
    return quantize_money(Decimal(str(units)) / Decimal(SCALE_UNITS))


def build_engine_info() -> dict[str, Any]:
    return {
        "python_version": sys.version.split()[0],
        "sql_engine": "duckdb" if duckdb is not None else "stdlib",
        "dataframe_engine": "pandas" if pd is not None else "stdlib",
        "monte_carlo_engine": "numpy" if np is not None else "stdlib",
        "chart_engine": "matplotlib" if plt is not None else "skipped",
        "installed_packages": {
            "duckdb": getattr(duckdb, "__version__", None) if duckdb is not None else None,
            "pandas": getattr(pd, "__version__", None) if pd is not None else None,
            "numpy": getattr(np, "__version__", None) if np is not None else None,
            "matplotlib": getattr(matplotlib, "__version__", None) if matplotlib is not None else None,
        },
    }


# ---------------------------------------------------------------------------
# Step 1: CSV Loading, Schema & Data Quality Audit
# ---------------------------------------------------------------------------
def load_and_audit_csv(csv_path: Path) -> tuple[list[TradeRow], list[TradeRow], dict[str, Any]]:
    if not csv_path.exists():
        raise FileNotFoundError(f"Input CSV not found: {csv_path}")

    with csv_path.open("r", encoding="utf-8-sig", newline="") as handle:
        reader = csv.DictReader(handle)
        if reader.fieldnames is None:
            raise ValueError(f"Input CSV has no header row: {csv_path}")
        actual_columns = [c.strip() for c in reader.fieldnames]
        raw_rows = list(reader)

    expected_set = set(EXPECTED_CSV_COLUMNS)
    actual_set = set(actual_columns)
    missing_columns = [c for c in EXPECTED_CSV_COLUMNS if c not in actual_set]
    extra_columns = [c for c in actual_columns if c not in expected_set]
    exact_header_order_match = tuple(actual_columns) == EXPECTED_CSV_COLUMNS

    if missing_columns:
        raise ValueError(
            f"Gold CSV schema validation failed; missing {len(missing_columns)} column(s): "
            f"{', '.join(missing_columns)}"
        )

    all_trades: list[TradeRow] = []
    status_counter: Counter[str] = Counter()
    trade_id_counter: Counter[str] = Counter()
    null_opened_count = 0
    null_closed_count = 0
    closed_missing_closed_at = 0
    null_net_pnl_count = 0
    account_ids: set[str] = set()
    account_names: set[str] = set()
    currencies: set[str] = set()
    timezones: set[str] = set()

    for raw in raw_rows:
        trade_id = (raw.get("trade_id") or "").strip()
        trade_id_counter[trade_id] += 1

        account_id = (raw.get("trading_account_id") or "").strip()
        account_name = (raw.get("account_name") or "").strip()
        currency = (raw.get("currency") or "USD").strip() or "USD"
        tz_name = (raw.get("timezone") or "UTC").strip() or "UTC"
        if account_id:
            account_ids.add(account_id)
        if account_name:
            account_names.add(account_name)
        currencies.add(currency)
        timezones.add(tz_name)

        status = (raw.get("status") or "UNKNOWN").strip().upper() or "UNKNOWN"
        status_counter[status] += 1

        opened_dt = parse_utc_timestamp(raw.get("opened_at_utc"))
        closed_dt = parse_utc_timestamp(raw.get("closed_at_utc"))
        if opened_dt is None:
            null_opened_count += 1
        if closed_dt is None:
            null_closed_count += 1
            if status == "CLOSED":
                closed_missing_closed_at += 1

        raw_net_pnl = parse_decimal_opt(raw.get("realized_net_pnl"))
        if raw_net_pnl is None:
            null_net_pnl_count += 1
        net_pnl = raw_net_pnl if raw_net_pnl is not None else D_ZERO

        gross_pnl = parse_decimal_zero(raw.get("realized_gross_pnl"))
        commission = parse_decimal_zero(raw.get("commission_total"))
        swap = parse_decimal_zero(raw.get("swap_total"))
        fee = parse_decimal_zero(raw.get("fee_total"))

        raw_cost = parse_decimal_opt(raw.get("total_cost_abs"))
        total_cost_abs = (
            abs(raw_cost)
            if raw_cost is not None
            else abs(commission) + abs(swap) + abs(fee)
        )

        holding_sec = parse_int_opt(raw.get("holding_duration_sec"))
        if holding_sec is None and opened_dt is not None and closed_dt is not None:
            holding_sec = max(0, int((closed_dt - opened_dt).total_seconds()))

        ref_open_ts = opened_dt or closed_dt
        session_raw = (raw.get("trading_session") or "").strip().upper()
        trading_session = session_raw if session_raw else classify_session(ref_open_ts)

        bucket_raw = (raw.get("holding_bucket") or "").strip().upper()
        holding_bucket = bucket_raw if bucket_raw else classify_holding_bucket(holding_sec)

        outcome_raw = (raw.get("outcome") or "").strip().upper()
        if outcome_raw in {"WIN", "LOSS", "BREAKEVEN"}:
            outcome = outcome_raw
        elif net_pnl > D_ZERO:
            outcome = "WIN"
        elif net_pnl < D_ZERO:
            outcome = "LOSS"
        else:
            outcome = "BREAKEVEN"

        strategy_tag = normalize_tag(raw.get("strategy_tag"))
        emotion_tag = normalize_tag(raw.get("emotion_tag"))
        mistake_tags = (raw.get("mistake_tags") or "").strip()

        raw_tagged = (raw.get("is_journal_tagged") or "").strip()
        if raw_tagged:
            is_journal_tagged = parse_bool(raw_tagged)
        else:
            is_journal_tagged = (strategy_tag != UNTAGGED) or (emotion_tag != UNTAGGED)

        symbol = (raw.get("symbol") or "").strip() or "UNKNOWN"
        direction = (raw.get("direction") or "").strip().upper() or "UNKNOWN"

        all_trades.append(
            TradeRow(
                trade_id=trade_id,
                trading_account_id=account_id,
                account_name=account_name,
                currency=currency,
                timezone_name=tz_name,
                symbol=symbol,
                direction=direction,
                status=status,
                opened_at_utc=opened_dt,
                closed_at_utc=closed_dt,
                opened_volume=parse_decimal_opt(raw.get("opened_volume")),
                closed_volume=parse_decimal_opt(raw.get("closed_volume")),
                avg_entry_price=parse_decimal_opt(raw.get("avg_entry_price")),
                avg_exit_price=parse_decimal_opt(raw.get("avg_exit_price")),
                realized_gross_pnl=gross_pnl,
                commission_total=commission,
                swap_total=swap,
                fee_total=fee,
                realized_net_pnl=net_pnl,
                initial_risk_amount=parse_decimal_opt(raw.get("initial_risk_amount")),
                r_multiple=parse_decimal_opt(raw.get("r_multiple")),
                strategy_tag=strategy_tag,
                emotion_tag=emotion_tag,
                mistake_tags=mistake_tags,
                rating=parse_int_opt(raw.get("rating")),
                trading_session=trading_session,
                open_hour_utc=parse_int_opt(raw.get("open_hour_utc")),
                open_day_of_week=parse_int_opt(raw.get("open_day_of_week")),
                holding_duration_sec=holding_sec,
                holding_bucket=holding_bucket,
                outcome=outcome,
                total_cost_abs=total_cost_abs,
                is_journal_tagged=is_journal_tagged,
            )
        )

    closed_trades = [t for t in all_trades if t.status == "CLOSED"]
    # Sort closed trades chronologically by closed_at_utc (fallback opened_at_utc), tiebreak trade_id
    epoch_min = datetime(1970, 1, 1, tzinfo=timezone.utc)
    closed_trades.sort(
        key=lambda t: (
            t.closed_at_utc or t.opened_at_utc or epoch_min,
            t.opened_at_utc or epoch_min,
            t.trade_id,
        )
    )

    duplicate_ids = sorted([tid for tid, cnt in trade_id_counter.items() if cnt > 1 and tid != ""])
    empty_trade_ids = trade_id_counter.get("", 0)
    tagged_closed = sum(1 for t in closed_trades if t.is_journal_tagged)
    journal_completeness_pct = (
        round((tagged_closed / len(closed_trades)) * 100.0, 4) if closed_trades else 0.0
    )

    opened_timestamps = [t.opened_at_utc for t in all_trades if t.opened_at_utc is not None]
    closed_timestamps = [t.closed_at_utc for t in closed_trades if t.closed_at_utc is not None]

    quality_audit: dict[str, Any] = {
        "schema_valid": len(missing_columns) == 0,
        "exact_header_order_match": exact_header_order_match,
        "expected_column_count": len(EXPECTED_CSV_COLUMNS),
        "actual_column_count": len(actual_columns),
        "missing_columns": missing_columns,
        "extra_columns": extra_columns,
        "total_rows": len(all_trades),
        "closed_rows": len(closed_trades),
        "non_closed_rows": len(all_trades) - len(closed_trades),
        "status_breakdown": dict(sorted(status_counter.items())),
        "duplicate_trade_id_count": len(duplicate_ids),
        "duplicate_trade_ids_sample": duplicate_ids[:25],
        "empty_trade_id_count": empty_trade_ids,
        "null_opened_at_utc_count": null_opened_count,
        "null_closed_at_utc_count": null_closed_count,
        "closed_trades_missing_closed_at_utc": closed_missing_closed_at,
        "null_realized_net_pnl_count": null_net_pnl_count,
        "journal_tagged_closed_count": tagged_closed,
        "journal_completeness_pct": journal_completeness_pct,
        "date_range_utc": {
            "earliest_opened_at_utc": format_utc_iso(min(opened_timestamps)) if opened_timestamps else None,
            "latest_closed_at_utc": format_utc_iso(max(closed_timestamps)) if closed_timestamps else None,
        },
        "account_context": {
            "account_ids": sorted(account_ids),
            "account_names": sorted(account_names),
            "currencies": sorted(currencies),
            "timezones": sorted(timezones),
        },
    }

    return all_trades, closed_trades, quality_audit


# ---------------------------------------------------------------------------
# Step 2: DuckDB SQL Analytics (with exact stdlib parity fallback)
# ---------------------------------------------------------------------------
def _format_slice_record(
    key: str,
    trade_count: int,
    winning: int,
    losing: int,
    breakeven: int,
    net_pnl: Decimal,
    gross_profit: Decimal,
    gross_loss_abs: Decimal,
    total_cost_abs: Decimal,
    total_volume: Decimal,
    avg_holding_seconds: int,
) -> dict[str, Any]:
    win_rate_pct = round((winning / trade_count) * 100.0, 4) if trade_count > 0 else 0.0
    profit_factor = (
        round(float(gross_profit / gross_loss_abs), 4) if gross_loss_abs > D_ZERO else None
    )
    expectancy = (net_pnl / Decimal(trade_count)) if trade_count > 0 else D_ZERO
    return {
        "key": key,
        "trade_count": int(trade_count),
        "winning_trades": int(winning),
        "losing_trades": int(losing),
        "breakeven_trades": int(breakeven),
        "win_rate_pct": win_rate_pct,
        "net_pnl": money_str(net_pnl),
        "gross_profit": money_str(gross_profit),
        "gross_loss_abs": money_str(gross_loss_abs),
        "profit_factor": profit_factor,
        "expectancy": money_str(expectancy),
        "total_cost_abs": money_str(total_cost_abs),
        "total_volume": money_str(total_volume),
        "avg_holding_seconds": int(avg_holding_seconds),
    }


def _order_slices(
    slices: list[dict[str, Any]],
    canonical_order: tuple[str, ...] | None = None,
) -> list[dict[str, Any]]:
    if canonical_order is not None:
        by_key = {s["key"]: s for s in slices}
        ordered = [by_key.pop(k) for k in canonical_order if k in by_key]
        remaining = sorted(
            by_key.values(),
            key=lambda s: (-Decimal(s["net_pnl"]), -s["trade_count"], s["key"]),
        )
        return ordered + remaining
    return sorted(
        slices,
        key=lambda s: (-Decimal(s["net_pnl"]), -s["trade_count"], s["key"]),
    )


def _compute_overtrading_days_stdlib(closed_trades: list[TradeRow]) -> dict[str, Any]:
    zone_cache: dict[str, ZoneInfo | timezone] = {}
    by_day: dict[str, list[TradeRow]] = defaultdict(list)
    for t in closed_trades:
        ref = t.closed_at_utc or t.opened_at_utc
        if ref is not None:
            tz_key = (t.timezone_name or "").strip()
            tz = zone_cache.get(tz_key)
            if tz is None:
                tz = resolve_zone(tz_key)
                zone_cache[tz_key] = tz
            local_day = ref.astimezone(tz).strftime("%Y-%m-%d")
            by_day[local_day].append(t)

    if not by_day:
        return {
            "count": 0,
            "active_trading_days": 0,
            "median_daily_trades": 0.0,
            "threshold_gt": OVERTRADING_MIN_FLOOR,
            "overtrading_net_pnl": money_str(D_ZERO),
            "flagged_dates": [],
        }

    daily_counts = [len(rows) for rows in by_day.values()]
    median_daily = float(statistics.median(daily_counts))
    threshold = max(OVERTRADING_MIN_FLOOR, 2.0 * median_daily)

    overtrading_net = D_ZERO
    flagged_dates: list[dict[str, Any]] = []
    for day_str in sorted(by_day.keys()):
        rows = by_day[day_str]
        if len(rows) > threshold:
            day_pnl = sum((r.realized_net_pnl for r in rows), D_ZERO)
            overtrading_net += day_pnl
            flagged_dates.append(
                {
                    "date_local": day_str,
                    "trade_count": len(rows),
                    "net_pnl": money_str(day_pnl),
                }
            )

    flagged_dates.sort(key=lambda d: (-d["trade_count"], d["date_local"]))
    return {
        "count": len(flagged_dates),
        "active_trading_days": len(by_day),
        "median_daily_trades": round(median_daily, 2),
        "threshold_gt": round(threshold, 2),
        "overtrading_net_pnl": money_str(overtrading_net),
        "flagged_dates": flagged_dates[:10],
    }


def run_duckdb_analytics(
    csv_path: Path,
    closed_trades: list[TradeRow],
) -> tuple[dict[str, list[dict[str, Any]]], dict[str, Any]]:
    """Run dimension attribution + HEDGING-safe revenge trading + Z-score lot spikes in DuckDB SQL."""
    con = duckdb.connect(database=":memory:")
    try:
        con.execute("SET TimeZone = 'UTC'")
        con.execute(
            """
            CREATE TABLE raw_gold_trades AS
            SELECT * FROM read_csv(?, header=true, all_varchar=true)
            """,
            [str(csv_path)],
        )

        con.execute(
            """
            CREATE VIEW closed_gold_trades AS
            SELECT
                ROW_NUMBER() OVER () AS row_uid,
                TRIM(trade_id) AS trade_id,
                COALESCE(NULLIF(TRIM(symbol), ''), 'UNKNOWN') AS symbol,
                UPPER(COALESCE(NULLIF(TRIM(direction), ''), 'UNKNOWN')) AS direction,
                UPPER(COALESCE(NULLIF(TRIM(status), ''), 'UNKNOWN')) AS status,
                TRY_CAST(NULLIF(TRIM(opened_at_utc), '') AS TIMESTAMPTZ) AS opened_ts,
                TRY_CAST(NULLIF(TRIM(closed_at_utc), '') AS TIMESTAMPTZ) AS closed_ts,
                TRY_CAST(NULLIF(TRIM(opened_volume), '') AS DECIMAL(12, 4)) AS opened_volume,
                TRY_CAST(NULLIF(TRIM(closed_volume), '') AS DECIMAL(12, 4)) AS closed_volume,
                COALESCE(TRY_CAST(NULLIF(TRIM(realized_net_pnl), '') AS DECIMAL(19, 4)), CAST(0 AS DECIMAL(19, 4))) AS realized_net_pnl,
                COALESCE(
                    ABS(TRY_CAST(NULLIF(TRIM(total_cost_abs), '') AS DECIMAL(19, 4))),
                    ABS(COALESCE(TRY_CAST(NULLIF(TRIM(commission_total), '') AS DECIMAL(19, 4)), CAST(0 AS DECIMAL(19, 4))))
                    + ABS(COALESCE(TRY_CAST(NULLIF(TRIM(swap_total), '') AS DECIMAL(19, 4)), CAST(0 AS DECIMAL(19, 4))))
                    + ABS(COALESCE(TRY_CAST(NULLIF(TRIM(fee_total), '') AS DECIMAL(19, 4)), CAST(0 AS DECIMAL(19, 4))))
                ) AS total_cost_abs,
                COALESCE(NULLIF(TRIM(strategy_tag), ''), 'UNTAGGED') AS strategy_tag,
                COALESCE(NULLIF(TRIM(emotion_tag), ''), 'UNTAGGED') AS emotion_tag,
                UPPER(
                    COALESCE(
                        NULLIF(TRIM(trading_session), ''),
                        CASE
                            WHEN EXTRACT(HOUR FROM COALESCE(
                                TRY_CAST(NULLIF(TRIM(opened_at_utc), '') AS TIMESTAMPTZ),
                                TRY_CAST(NULLIF(TRIM(closed_at_utc), '') AS TIMESTAMPTZ)
                            )) BETWEEN 0 AND 6 THEN 'ASIA'
                            WHEN EXTRACT(HOUR FROM COALESCE(
                                TRY_CAST(NULLIF(TRIM(opened_at_utc), '') AS TIMESTAMPTZ),
                                TRY_CAST(NULLIF(TRIM(closed_at_utc), '') AS TIMESTAMPTZ)
                            )) BETWEEN 7 AND 11 THEN 'LONDON'
                            WHEN EXTRACT(HOUR FROM COALESCE(
                                TRY_CAST(NULLIF(TRIM(opened_at_utc), '') AS TIMESTAMPTZ),
                                TRY_CAST(NULLIF(TRIM(closed_at_utc), '') AS TIMESTAMPTZ)
                            )) BETWEEN 12 AND 15 THEN 'LONDON_NY_OVERLAP'
                            WHEN EXTRACT(HOUR FROM COALESCE(
                                TRY_CAST(NULLIF(TRIM(opened_at_utc), '') AS TIMESTAMPTZ),
                                TRY_CAST(NULLIF(TRIM(closed_at_utc), '') AS TIMESTAMPTZ)
                            )) BETWEEN 16 AND 20 THEN 'NEW_YORK'
                            ELSE 'OFF_HOURS'
                        END
                    )
                ) AS trading_session,
                UPPER(
                    COALESCE(
                        NULLIF(TRIM(holding_bucket), ''),
                        CASE
                            WHEN TRY_CAST(NULLIF(TRIM(holding_duration_sec), '') AS BIGINT) IS NULL THEN 'UNKNOWN'
                            WHEN TRY_CAST(NULLIF(TRIM(holding_duration_sec), '') AS BIGINT) < 900 THEN 'SCALP_LT_15M'
                            WHEN TRY_CAST(NULLIF(TRIM(holding_duration_sec), '') AS BIGINT) < 7200 THEN 'INTRADAY_15M_2H'
                            WHEN TRY_CAST(NULLIF(TRIM(holding_duration_sec), '') AS BIGINT) < 86400 THEN 'SESSION_2H_24H'
                            ELSE 'SWING_GT_24H'
                        END
                    )
                ) AS holding_bucket,
                COALESCE(
                    TRY_CAST(NULLIF(TRIM(holding_duration_sec), '') AS BIGINT),
                    CASE
                        WHEN TRY_CAST(NULLIF(TRIM(opened_at_utc), '') AS TIMESTAMPTZ) IS NOT NULL
                         AND TRY_CAST(NULLIF(TRIM(closed_at_utc), '') AS TIMESTAMPTZ) IS NOT NULL
                        THEN GREATEST(
                            0,
                            CAST(
                                ROUND(
                                    EXTRACT(EPOCH FROM TRY_CAST(NULLIF(TRIM(closed_at_utc), '') AS TIMESTAMPTZ))
                                    - EXTRACT(EPOCH FROM TRY_CAST(NULLIF(TRIM(opened_at_utc), '') AS TIMESTAMPTZ))
                                ) AS BIGINT
                            )
                        )
                        ELSE NULL
                    END
                ) AS holding_duration_sec
            FROM raw_gold_trades
            WHERE UPPER(COALESCE(NULLIF(TRIM(status), ''), '')) = 'CLOSED'
            """
        )

        def query_dimension(col_name: str, canonical: tuple[str, ...] | None = None) -> list[dict[str, Any]]:
            rows = con.execute(
                f"""
                SELECT
                    {col_name} AS dim_key,
                    COUNT(*) AS trade_count,
                    SUM(CASE WHEN realized_net_pnl > 0 THEN 1 ELSE 0 END) AS winning_trades,
                    SUM(CASE WHEN realized_net_pnl < 0 THEN 1 ELSE 0 END) AS losing_trades,
                    SUM(CASE WHEN realized_net_pnl = 0 THEN 1 ELSE 0 END) AS breakeven_trades,
                    SUM(realized_net_pnl) AS net_pnl,
                    SUM(CASE WHEN realized_net_pnl > 0 THEN realized_net_pnl ELSE CAST(0 AS DECIMAL(19, 4)) END) AS gross_profit,
                    SUM(CASE WHEN realized_net_pnl < 0 THEN ABS(realized_net_pnl) ELSE CAST(0 AS DECIMAL(19, 4)) END) AS gross_loss_abs,
                    SUM(total_cost_abs) AS total_cost_abs,
                    SUM(
                        CASE
                            WHEN COALESCE(closed_volume, CAST(0 AS DECIMAL(12, 4))) > 0 THEN closed_volume
                            ELSE COALESCE(opened_volume, CAST(0 AS DECIMAL(12, 4)))
                        END
                    ) AS total_volume,
                    COALESCE(SUM(holding_duration_sec), 0) AS hold_sum,
                    COUNT(holding_duration_sec) AS hold_n
                FROM closed_gold_trades
                GROUP BY {col_name}
                """
            ).fetchall()

            slices = [
                _format_slice_record(
                    key=str(r[0]),
                    trade_count=int(r[1]),
                    winning=int(r[2]),
                    losing=int(r[3]),
                    breakeven=int(r[4]),
                    net_pnl=Decimal(str(r[5])),
                    gross_profit=Decimal(str(r[6])),
                    gross_loss_abs=Decimal(str(r[7])),
                    total_cost_abs=Decimal(str(r[8])),
                    total_volume=Decimal(str(r[9])),
                    avg_holding_seconds=round_half_up_int(int(r[10]), int(r[11])),
                )
                for r in rows
            ]
            return _order_slices(slices, canonical)

        dimensions = {
            "by_session": query_dimension("trading_session", SESSION_ORDER),
            "by_symbol": query_dimension("symbol"),
            "by_strategy": query_dimension("strategy_tag"),
            "by_emotion": query_dimension("emotion_tag"),
            "by_holding_bucket": query_dimension("holding_bucket", HOLDING_BUCKET_ORDER),
        }

        # HEDGING-safe Revenge Trading query: latest prior closed trade <= curr.opened_ts
        # (matches BehavioralAnomalyDetector.java 1:1; skips trades missing opened_ts)
        revenge_rows = con.execute(
            """
            WITH candidate_predecessors AS (
                SELECT
                    c.row_uid,
                    c.trade_id,
                    c.symbol,
                    c.opened_ts,
                    c.closed_ts,
                    c.realized_net_pnl,
                    p.trade_id AS prev_trade_id,
                    p.closed_ts AS prev_closed_ts,
                    p.realized_net_pnl AS prev_net_pnl,
                    ROW_NUMBER() OVER (
                        PARTITION BY c.row_uid
                        ORDER BY
                            p.closed_ts DESC NULLS LAST,
                            p.opened_ts DESC NULLS LAST,
                            p.trade_id DESC NULLS LAST
                    ) AS rn
                FROM closed_gold_trades c
                LEFT JOIN closed_gold_trades p
                    ON c.opened_ts IS NOT NULL
                   AND p.closed_ts IS NOT NULL
                   AND p.closed_ts <= c.opened_ts
                   AND (EXTRACT(EPOCH FROM c.opened_ts) - EXTRACT(EPOCH FROM p.closed_ts)) <= ?
                   AND p.row_uid <> c.row_uid
                   AND (c.trade_id = '' OR p.trade_id <> c.trade_id)
            ),
            latest_prior AS (
                SELECT
                    trade_id,
                    symbol,
                    opened_ts,
                    closed_ts,
                    realized_net_pnl,
                    prev_trade_id,
                    prev_closed_ts,
                    prev_net_pnl,
                    CASE
                        WHEN opened_ts IS NOT NULL AND prev_closed_ts IS NOT NULL
                        THEN (EXTRACT(EPOCH FROM opened_ts) - EXTRACT(EPOCH FROM prev_closed_ts))
                        ELSE NULL
                    END AS elapsed_sec
                FROM candidate_predecessors
                WHERE rn = 1
            )
            SELECT
                trade_id,
                symbol,
                opened_ts,
                closed_ts,
                realized_net_pnl,
                prev_trade_id,
                prev_net_pnl,
                elapsed_sec,
                CASE
                    WHEN opened_ts IS NOT NULL
                     AND prev_net_pnl < 0
                     AND elapsed_sec IS NOT NULL
                     AND elapsed_sec >= 0
                     AND elapsed_sec <= ?
                    THEN TRUE
                    ELSE FALSE
                END AS is_revenge
            FROM latest_prior
            ORDER BY COALESCE(opened_ts, closed_ts) ASC, trade_id ASC
            """,
            [REVENGE_WINDOW_SECONDS, REVENGE_WINDOW_SECONDS],
        ).fetchall()

        revenge_count = 0
        revenge_wins = 0
        revenge_net = D_ZERO
        non_revenge_count = 0
        non_revenge_wins = 0
        non_revenge_net = D_ZERO
        revenge_samples: list[dict[str, Any]] = []

        for row in revenge_rows:
            tid, sym, opened_ts, closed_ts, net_pnl_raw, prev_tid, prev_pnl_raw, elapsed_sec, is_rev = row
            pnl_dec = Decimal(str(net_pnl_raw))
            if is_rev:
                revenge_count += 1
                revenge_net += pnl_dec
                if pnl_dec > D_ZERO:
                    revenge_wins += 1
                revenge_samples.append(
                    {
                        "trade_id": str(tid),
                        "symbol": str(sym),
                        "opened_at_utc": format_utc_iso(opened_ts) if isinstance(opened_ts, datetime) else str(opened_ts or ""),
                        "minutes_after_loss": round(float(elapsed_sec) / 60.0, 2),
                        "previous_trade_id": str(prev_tid or ""),
                        "previous_net_pnl": money_str(Decimal(str(prev_pnl_raw))),
                        "realized_net_pnl": money_str(pnl_dec),
                    }
                )
            else:
                non_revenge_count += 1
                non_revenge_net += pnl_dec
                if pnl_dec > D_ZERO:
                    non_revenge_wins += 1

        revenge_samples.sort(key=lambda s: (Decimal(s["realized_net_pnl"]), s["trade_id"]))

        # Per-symbol Z-Score Lot-Size Spike query (z >= 2.0, min sample size 6 with global fallback)
        spike_rows = con.execute(
            """
            WITH sym_stats AS (
                SELECT
                    symbol,
                    COUNT(*) AS sym_n,
                    AVG(CAST(opened_volume AS DOUBLE)) AS sym_mean,
                    STDDEV_SAMP(CAST(opened_volume AS DOUBLE)) AS sym_std
                FROM closed_gold_trades
                WHERE opened_volume IS NOT NULL
                GROUP BY symbol
            ),
            global_stats AS (
                SELECT
                    COUNT(*) AS glob_n,
                    AVG(CAST(opened_volume AS DOUBLE)) AS glob_mean,
                    STDDEV_SAMP(CAST(opened_volume AS DOUBLE)) AS glob_std
                FROM closed_gold_trades
                WHERE opened_volume IS NOT NULL
            ),
            scored AS (
                SELECT
                    t.trade_id,
                    t.symbol,
                    t.opened_ts,
                    t.opened_volume,
                    t.realized_net_pnl,
                    CASE
                        WHEN s.sym_n >= ? THEN s.sym_mean
                        WHEN g.glob_n >= ? THEN g.glob_mean
                        ELSE NULL
                    END AS baseline_mean,
                    CASE
                        WHEN s.sym_n >= ? THEN s.sym_std
                        WHEN g.glob_n >= ? THEN g.glob_std
                        ELSE NULL
                    END AS baseline_std,
                    CASE
                        WHEN s.sym_n >= ? AND s.sym_std > 0
                        THEN (CAST(t.opened_volume AS DOUBLE) - s.sym_mean) / s.sym_std
                        WHEN (s.sym_n IS NULL OR s.sym_n < ?) AND g.glob_n >= ? AND g.glob_std > 0
                        THEN (CAST(t.opened_volume AS DOUBLE) - g.glob_mean) / g.glob_std
                        ELSE NULL
                    END AS z_score
                FROM closed_gold_trades t
                LEFT JOIN sym_stats s ON s.symbol = t.symbol
                CROSS JOIN global_stats g
            )
            SELECT
                trade_id,
                symbol,
                opened_ts,
                opened_volume,
                realized_net_pnl,
                baseline_mean,
                baseline_std,
                z_score
            FROM scored
            """,
            [
                LOT_SPIKE_MIN_SAMPLE_SIZE,
                LOT_SPIKE_MIN_SAMPLE_SIZE,
                LOT_SPIKE_MIN_SAMPLE_SIZE,
                LOT_SPIKE_MIN_SAMPLE_SIZE,
                LOT_SPIKE_MIN_SAMPLE_SIZE,
                LOT_SPIKE_MIN_SAMPLE_SIZE,
                LOT_SPIKE_MIN_SAMPLE_SIZE,
            ],
        ).fetchall()

        spike_count = 0
        spike_wins = 0
        spike_net = D_ZERO
        non_spike_net = D_ZERO
        spike_samples: list[dict[str, Any]] = []

        for row in spike_rows:
            tid, sym, opened_ts, vol_raw, pnl_raw, b_mean, b_std, z_val = row
            pnl_dec = Decimal(str(pnl_raw))
            z_dec = (
                Decimal(str(z_val)).quantize(MONEY_QUANT, rounding=ROUND_HALF_UP)
                if z_val is not None and not math.isnan(float(z_val)) and not math.isinf(float(z_val))
                else None
            )
            if z_dec is not None and z_dec >= LOT_SPIKE_Z_THRESHOLD_DEC:
                spike_count += 1
                spike_net += pnl_dec
                if pnl_dec > D_ZERO:
                    spike_wins += 1
                spike_samples.append(
                    {
                        "trade_id": str(tid),
                        "symbol": str(sym),
                        "opened_at_utc": format_utc_iso(opened_ts) if isinstance(opened_ts, datetime) else str(opened_ts or ""),
                        "opened_volume": money_str(Decimal(str(vol_raw))),
                        "baseline_mean_volume": float(
                            Decimal(str(b_mean)).quantize(MONEY_QUANT, rounding=ROUND_HALF_UP)
                        ),
                        "z_score": float(z_dec),
                        "realized_net_pnl": money_str(pnl_dec),
                    }
                )
            else:
                non_spike_net += pnl_dec

        spike_samples.sort(key=lambda s: (-s["z_score"], s["trade_id"]))

        total_closed = len(closed_trades)
        anomalies = {
            "revenge_trading": {
                "method": "duckdb_sql_latest_prior_closed",
                "window_minutes": REVENGE_WINDOW_SECONDS // 60,
                "count": revenge_count,
                "pct_of_closed_trades": round((revenge_count / total_closed) * 100.0, 4) if total_closed else 0.0,
                "revenge_net_pnl": money_str(revenge_net),
                "non_revenge_net_pnl": money_str(non_revenge_net),
                "revenge_win_rate_pct": round((revenge_wins / revenge_count) * 100.0, 4) if revenge_count else None,
                "non_revenge_win_rate_pct": round((non_revenge_wins / non_revenge_count) * 100.0, 4)
                if non_revenge_count
                else None,
                "avg_revenge_pnl": money_str(revenge_net / Decimal(revenge_count)) if revenge_count else None,
                "avg_non_revenge_pnl": money_str(non_revenge_net / Decimal(non_revenge_count))
                if non_revenge_count
                else None,
                "samples": revenge_samples[:10],
            },
            "lot_size_spikes": {
                "method": "duckdb_sql_zscore",
                "z_threshold": LOT_SPIKE_Z_THRESHOLD,
                "min_sample_size": LOT_SPIKE_MIN_SAMPLE_SIZE,
                "count": spike_count,
                "pct_of_closed_trades": round((spike_count / total_closed) * 100.0, 4) if total_closed else 0.0,
                "lot_spike_net_pnl": money_str(spike_net),
                "non_spike_net_pnl": money_str(non_spike_net),
                "lot_spike_win_rate_pct": round((spike_wins / spike_count) * 100.0, 4) if spike_count else None,
                "samples": spike_samples[:10],
            },
            "overtrading_days": _compute_overtrading_days_stdlib(closed_trades),
        }

        return dimensions, anomalies
    finally:
        con.close()


def run_stdlib_analytics(
    closed_trades: list[TradeRow],
) -> tuple[dict[str, list[dict[str, Any]]], dict[str, Any]]:
    """Pure Python stdlib analytics matching DuckDB SQL semantics 1:1."""

    def aggregate_dimension(
        extractor: Any,
        canonical: tuple[str, ...] | None = None,
    ) -> list[dict[str, Any]]:
        buckets: dict[str, dict[str, Any]] = {}
        for t in closed_trades:
            key = extractor(t)
            acc = buckets.get(key)
            if acc is None:
                acc = {
                    "count": 0,
                    "wins": 0,
                    "losses": 0,
                    "be": 0,
                    "net": D_ZERO,
                    "gp": D_ZERO,
                    "gl": D_ZERO,
                    "cost": D_ZERO,
                    "vol": D_ZERO,
                    "hold_sum": 0,
                    "hold_n": 0,
                }
                buckets[key] = acc
            acc["count"] += 1
            pnl = t.realized_net_pnl
            acc["net"] += pnl
            if pnl > D_ZERO:
                acc["wins"] += 1
                acc["gp"] += pnl
            elif pnl < D_ZERO:
                acc["losses"] += 1
                acc["gl"] += abs(pnl)
            else:
                acc["be"] += 1
            acc["cost"] += t.total_cost_abs
            vol = (
                t.closed_volume
                if (t.closed_volume is not None and t.closed_volume > D_ZERO)
                else (t.opened_volume or D_ZERO)
            )
            acc["vol"] += vol
            if t.holding_duration_sec is not None:
                acc["hold_sum"] += t.holding_duration_sec
                acc["hold_n"] += 1

        slices = [
            _format_slice_record(
                key=k,
                trade_count=v["count"],
                winning=v["wins"],
                losing=v["losses"],
                breakeven=v["be"],
                net_pnl=v["net"],
                gross_profit=v["gp"],
                gross_loss_abs=v["gl"],
                total_cost_abs=v["cost"],
                total_volume=v["vol"],
                avg_holding_seconds=round_half_up_int(v["hold_sum"], v["hold_n"]),
            )
            for k, v in buckets.items()
        ]
        return _order_slices(slices, canonical)

    dimensions = {
        "by_session": aggregate_dimension(lambda t: t.trading_session, SESSION_ORDER),
        "by_symbol": aggregate_dimension(lambda t: t.symbol),
        "by_strategy": aggregate_dimension(lambda t: t.strategy_tag),
        "by_emotion": aggregate_dimension(lambda t: t.emotion_tag),
        "by_holding_bucket": aggregate_dimension(lambda t: t.holding_bucket, HOLDING_BUCKET_ORDER),
    }

    # HEDGING-safe Revenge Trading: latest prior closed trade <= curr.opened_at_utc
    # (O(N) advancing cursor over closed_sorted; skips trades missing opened_at_utc)
    epoch_max = datetime(9999, 12, 31, 23, 59, 59, 999999, tzinfo=timezone.utc)
    with_open = [t for t in closed_trades if t.opened_at_utc is not None]
    without_open = [t for t in closed_trades if t.opened_at_utc is None]
    with_open.sort(key=lambda t: (t.opened_at_utc, t.trade_id))

    closed_sorted = [t for t in closed_trades if t.closed_at_utc is not None]
    closed_sorted.sort(
        key=lambda t: (
            t.closed_at_utc,
            t.opened_at_utc if t.opened_at_utc is not None else epoch_max,
            t.trade_id,
        )
    )

    revenge_window = timedelta(seconds=REVENGE_WINDOW_SECONDS)
    revenge_count = 0
    revenge_wins = 0
    revenge_net = D_ZERO
    non_revenge_count = 0
    non_revenge_wins = 0
    non_revenge_net = D_ZERO
    revenge_samples: list[dict[str, Any]] = []

    cursor = 0
    n_closed_ts = len(closed_sorted)
    for curr in with_open:
        curr_open = curr.opened_at_utc
        assert curr_open is not None
        while cursor < n_closed_ts and closed_sorted[cursor].closed_at_utc <= curr_open:
            cursor += 1

        prev_trade: TradeRow | None = None
        idx = cursor - 1
        while idx >= 0:
            cand = closed_sorted[idx]
            if cand is not curr and (not curr.trade_id or cand.trade_id != curr.trade_id):
                prev_trade = cand
                break
            idx -= 1

        is_revenge = False
        elapsed_sec: float | None = None
        if (
            prev_trade is not None
            and prev_trade.closed_at_utc is not None
            and prev_trade.realized_net_pnl < D_ZERO
        ):
            delta = curr_open - prev_trade.closed_at_utc
            if timedelta(0) <= delta <= revenge_window:
                is_revenge = True
                elapsed_sec = delta.total_seconds()

        if is_revenge and prev_trade is not None and elapsed_sec is not None:
            revenge_count += 1
            revenge_net += curr.realized_net_pnl
            if curr.realized_net_pnl > D_ZERO:
                revenge_wins += 1
            revenge_samples.append(
                {
                    "trade_id": curr.trade_id,
                    "symbol": curr.symbol,
                    "opened_at_utc": format_utc_iso(curr.opened_at_utc),
                    "minutes_after_loss": round(elapsed_sec / 60.0, 2),
                    "previous_trade_id": prev_trade.trade_id,
                    "previous_net_pnl": money_str(prev_trade.realized_net_pnl),
                    "realized_net_pnl": money_str(curr.realized_net_pnl),
                }
            )
        else:
            non_revenge_count += 1
            non_revenge_net += curr.realized_net_pnl
            if curr.realized_net_pnl > D_ZERO:
                non_revenge_wins += 1

    for curr in without_open:
        non_revenge_count += 1
        non_revenge_net += curr.realized_net_pnl
        if curr.realized_net_pnl > D_ZERO:
            non_revenge_wins += 1

    revenge_samples.sort(key=lambda s: (Decimal(s["realized_net_pnl"]), s["trade_id"]))

    # Per-symbol Z-Score Lot-Size Spikes (z >= 2.0, min sample size 6, global fallback)
    vols_by_symbol: dict[str, list[Decimal]] = defaultdict(list)
    all_vols: list[Decimal] = []
    for t in closed_trades:
        if t.opened_volume is not None:
            vols_by_symbol[t.symbol].append(t.opened_volume)
            all_vols.append(t.opened_volume)

    sym_stats: dict[str, tuple[Decimal, Decimal]] = {}
    for sym, vals in vols_by_symbol.items():
        if len(vals) >= LOT_SPIKE_MIN_SAMPLE_SIZE:
            sym_stats[sym] = compute_volume_stats_decimal(vals)

    global_stats: tuple[Decimal, Decimal] | None = (
        compute_volume_stats_decimal(all_vols)
        if len(all_vols) >= LOT_SPIKE_MIN_SAMPLE_SIZE
        else None
    )

    spike_count = 0
    spike_wins = 0
    spike_net = D_ZERO
    non_spike_net = D_ZERO
    spike_samples: list[dict[str, Any]] = []

    for t in closed_trades:
        flagged = False
        if t.opened_volume is not None:
            stats_pair = sym_stats[t.symbol] if t.symbol in sym_stats else global_stats
            if stats_pair is not None:
                mean_v, std_v = stats_pair
                if std_v > D_ZERO:
                    z_dec = ((t.opened_volume - mean_v) / std_v).quantize(
                        MONEY_QUANT, rounding=ROUND_HALF_UP
                    )
                    if z_dec >= LOT_SPIKE_Z_THRESHOLD_DEC:
                        flagged = True
                        spike_count += 1
                        spike_net += t.realized_net_pnl
                        if t.realized_net_pnl > D_ZERO:
                            spike_wins += 1
                        spike_samples.append(
                            {
                                "trade_id": t.trade_id,
                                "symbol": t.symbol,
                                "opened_at_utc": format_utc_iso(t.opened_at_utc),
                                "opened_volume": money_str(t.opened_volume),
                                "baseline_mean_volume": float(
                                    mean_v.quantize(MONEY_QUANT, rounding=ROUND_HALF_UP)
                                ),
                                "z_score": float(z_dec),
                                "realized_net_pnl": money_str(t.realized_net_pnl),
                            }
                        )
        if not flagged:
            non_spike_net += t.realized_net_pnl

    spike_samples.sort(key=lambda s: (-s["z_score"], s["trade_id"]))

    total_closed = len(closed_trades)
    anomalies = {
        "revenge_trading": {
            "method": "stdlib_latest_prior_closed",
            "window_minutes": REVENGE_WINDOW_SECONDS // 60,
            "count": revenge_count,
            "pct_of_closed_trades": round((revenge_count / total_closed) * 100.0, 4) if total_closed else 0.0,
            "revenge_net_pnl": money_str(revenge_net),
            "non_revenge_net_pnl": money_str(non_revenge_net),
            "revenge_win_rate_pct": round((revenge_wins / revenge_count) * 100.0, 4) if revenge_count else None,
            "non_revenge_win_rate_pct": round((non_revenge_wins / non_revenge_count) * 100.0, 4)
            if non_revenge_count
            else None,
            "avg_revenge_pnl": money_str(revenge_net / Decimal(revenge_count)) if revenge_count else None,
            "avg_non_revenge_pnl": money_str(non_revenge_net / Decimal(non_revenge_count))
            if non_revenge_count
            else None,
            "samples": revenge_samples[:10],
        },
        "lot_size_spikes": {
            "method": "stdlib_zscore",
            "z_threshold": LOT_SPIKE_Z_THRESHOLD,
            "min_sample_size": LOT_SPIKE_MIN_SAMPLE_SIZE,
            "count": spike_count,
            "pct_of_closed_trades": round((spike_count / total_closed) * 100.0, 4) if total_closed else 0.0,
            "lot_spike_net_pnl": money_str(spike_net),
            "non_spike_net_pnl": money_str(non_spike_net),
            "lot_spike_win_rate_pct": round((spike_wins / spike_count) * 100.0, 4) if spike_count else None,
            "samples": spike_samples[:10],
        },
        "overtrading_days": _compute_overtrading_days_stdlib(closed_trades),
    }

    return dimensions, anomalies


def compute_strategy_emotion_cohorts(closed_trades: list[TradeRow]) -> list[dict[str, Any]]:
    """Compute Strategy × Emotion behavioral cohorts (Pandas when installed, stdlib fallback otherwise)."""
    if not closed_trades:
        return []

    if pd is not None:
        df = pd.DataFrame(
            [
                {
                    "strategy_tag": t.strategy_tag,
                    "emotion_tag": t.emotion_tag,
                    "pnl_units": decimal_to_units(t.realized_net_pnl),
                    "is_win": 1 if t.realized_net_pnl > D_ZERO else 0,
                }
                for t in closed_trades
            ]
        )
        grouped = (
            df.groupby(["strategy_tag", "emotion_tag"], as_index=False)
            .agg(
                trade_count=("pnl_units", "size"),
                winning_trades=("is_win", "sum"),
                net_pnl_units=("pnl_units", "sum"),
            )
            .sort_values(
                by=["net_pnl_units", "trade_count", "strategy_tag", "emotion_tag"],
                ascending=[False, False, True, True],
            )
        )
        cohorts: list[dict[str, Any]] = []
        for row in grouped.itertuples(index=False):
            count = int(row.trade_count)
            wins = int(row.winning_trades)
            net_dec = units_to_decimal(int(row.net_pnl_units))
            cohorts.append(
                {
                    "strategy_tag": str(row.strategy_tag),
                    "emotion_tag": str(row.emotion_tag),
                    "trade_count": count,
                    "winning_trades": wins,
                    "win_rate_pct": round((wins / count) * 100.0, 4) if count else 0.0,
                    "net_pnl": money_str(net_dec),
                    "expectancy": money_str(net_dec / Decimal(count)) if count else money_str(D_ZERO),
                }
            )
        return cohorts

    buckets: dict[tuple[str, str], dict[str, Any]] = {}
    for t in closed_trades:
        key = (t.strategy_tag, t.emotion_tag)
        acc = buckets.get(key)
        if acc is None:
            acc = {"count": 0, "wins": 0, "net": D_ZERO}
            buckets[key] = acc
        acc["count"] += 1
        if t.realized_net_pnl > D_ZERO:
            acc["wins"] += 1
        acc["net"] += t.realized_net_pnl

    cohorts_py = [
        {
            "strategy_tag": strat,
            "emotion_tag": emo,
            "trade_count": v["count"],
            "winning_trades": v["wins"],
            "win_rate_pct": round((v["wins"] / v["count"]) * 100.0, 4) if v["count"] else 0.0,
            "net_pnl": money_str(v["net"]),
            "expectancy": money_str(v["net"] / Decimal(v["count"])) if v["count"] else money_str(D_ZERO),
        }
        for (strat, emo), v in buckets.items()
    ]
    cohorts_py.sort(key=lambda c: (-Decimal(c["net_pnl"]), -c["trade_count"], c["strategy_tag"], c["emotion_tag"]))
    return cohorts_py


# ---------------------------------------------------------------------------
# Step 3: Quantitative Metrics (exact Decimal arithmetic matching backend)
# ---------------------------------------------------------------------------
def compute_quant_metrics(
    closed_trades: list[TradeRow],
    starting_equity: Decimal,
) -> dict[str, Any]:
    n = len(closed_trades)
    if n == 0:
        return {
            "closed_trade_count": 0,
            "winning_trades": 0,
            "losing_trades": 0,
            "breakeven_trades": 0,
            "net_pnl": money_str(D_ZERO),
            "gross_profit": money_str(D_ZERO),
            "gross_loss_abs": money_str(D_ZERO),
            "total_cost_abs": money_str(D_ZERO),
            "win_rate_pct": 0.0,
            "profit_factor": None,
            "payoff_ratio": None,
            "expectancy": money_str(D_ZERO),
            "kelly_fraction_pct": None,
            "half_kelly_fraction_pct": None,
            "trade_sharpe_ratio": None,
            "trade_sortino_ratio": None,
            "cost_drag_pct": None,
            "max_historical_drawdown_abs": money_str(D_ZERO),
            "max_historical_drawdown_pct": 0.0,
            "recovery_factor": None,
            "max_win_streak": 0,
            "max_loss_streak": 0,
            "avg_holding_seconds": 0,
            "avg_r_multiple": None,
        }

    winning = 0
    losing = 0
    breakeven = 0
    cur_win = 0
    cur_loss = 0
    max_win_streak = 0
    max_loss_streak = 0

    net_pnl = D_ZERO
    gross_profit = D_ZERO
    gross_loss_abs = D_ZERO
    total_cost_abs = D_ZERO

    cum_pnl = D_ZERO
    peak_cum_pnl = D_ZERO
    max_dd_abs = D_ZERO
    peak_equity = starting_equity
    max_dd_pct = 0.0

    holding_sum = 0
    holding_count = 0
    r_values: list[Decimal] = []
    pnls: list[Decimal] = []

    for t in closed_trades:
        pnl = t.realized_net_pnl
        pnls.append(pnl)
        net_pnl += pnl
        total_cost_abs += t.total_cost_abs

        if pnl > D_ZERO:
            winning += 1
            gross_profit += pnl
            cur_win += 1
            cur_loss = 0
            if cur_win > max_win_streak:
                max_win_streak = cur_win
        elif pnl < D_ZERO:
            losing += 1
            gross_loss_abs += abs(pnl)
            cur_loss += 1
            cur_win = 0
            if cur_loss > max_loss_streak:
                max_loss_streak = cur_loss
        else:
            breakeven += 1
            cur_win = 0
            cur_loss = 0

        cum_pnl += pnl
        if cum_pnl > peak_cum_pnl:
            peak_cum_pnl = cum_pnl
        dd_abs = peak_cum_pnl - cum_pnl
        if dd_abs > max_dd_abs:
            max_dd_abs = dd_abs

        curr_equity = starting_equity + cum_pnl
        if curr_equity > peak_equity:
            peak_equity = curr_equity
        if peak_equity > D_ZERO:
            dd_pct = float((peak_equity - curr_equity) / peak_equity) * 100.0
            dd_pct = min(100.0, max(0.0, dd_pct))
            if dd_pct > max_dd_pct:
                max_dd_pct = dd_pct

        if t.holding_duration_sec is not None:
            holding_sum += t.holding_duration_sec
            holding_count += 1
        if t.r_multiple is not None:
            r_values.append(t.r_multiple)

    count_dec = Decimal(n)
    win_rate_pct = float(
        ((Decimal(winning) * D_HUNDRED) / count_dec).quantize(MONEY_QUANT, rounding=ROUND_HALF_UP)
    )
    profit_factor = (
        float((gross_profit / gross_loss_abs).quantize(MONEY_QUANT, rounding=ROUND_HALF_UP))
        if gross_loss_abs > D_ZERO
        else None
    )

    raw_payoff_ratio: Decimal | None = None
    payoff_ratio: Decimal | None = None
    if losing > 0 and gross_loss_abs > D_ZERO:
        avg_win = (
            (gross_profit / Decimal(winning)).quantize(RATIO_QUANT, rounding=ROUND_HALF_UP)
            if winning > 0
            else D_ZERO
        )
        avg_loss_abs = (gross_loss_abs / Decimal(losing)).quantize(RATIO_QUANT, rounding=ROUND_HALF_UP)
        if avg_loss_abs > D_ZERO:
            raw_payoff_ratio = (avg_win / avg_loss_abs).quantize(RATIO_QUANT, rounding=ROUND_HALF_UP)
            payoff_ratio = raw_payoff_ratio.quantize(MONEY_QUANT, rounding=ROUND_HALF_UP)

    expectancy = net_pnl / count_dec

    kelly_pct: float | None = None
    half_kelly_pct: float | None = None
    decisive = winning + losing
    if decisive > 0 and raw_payoff_ratio is not None and raw_payoff_ratio > D_ZERO:
        decisive_dec = Decimal(decisive)
        win_prob = (Decimal(winning) / decisive_dec).quantize(RATIO_QUANT, rounding=ROUND_HALF_UP)
        loss_prob = (Decimal(losing) / decisive_dec).quantize(RATIO_QUANT, rounding=ROUND_HALF_UP)
        loss_over_payoff = (loss_prob / raw_payoff_ratio).quantize(RATIO_QUANT, rounding=ROUND_HALF_UP)
        raw_kelly = (win_prob - loss_over_payoff) * D_HUNDRED
        clamped_kelly = max(D_NEG_HUNDRED, min(D_HUNDRED, raw_kelly)).quantize(
            MONEY_QUANT, rounding=ROUND_HALF_UP
        )
        kelly_pct = float(clamped_kelly)
        half_kelly_pct = float((clamped_kelly / D_TWO).quantize(MONEY_QUANT, rounding=ROUND_HALF_UP))

    trade_sharpe: float | None = None
    trade_sortino: float | None = None
    if n >= 2:
        mean_dec = (net_pnl / count_dec).quantize(RATIO_QUANT, rounding=ROUND_HALF_UP)
        sum_sq_diff = sum(((p - mean_dec) * (p - mean_dec) for p in pnls), D_ZERO)
        sum_downside_sq = sum((p * p for p in pnls if p < D_ZERO), D_ZERO)

        sample_var = (sum_sq_diff / Decimal(n - 1)).quantize(VAR_QUANT, rounding=ROUND_HALF_UP)
        if sample_var > D_ZERO:
            sample_std = sample_var.sqrt()
            if sample_std > D_ZERO:
                trade_sharpe = float((mean_dec / sample_std).quantize(MONEY_QUANT, rounding=ROUND_HALF_UP))

        downside_var = (sum_downside_sq / count_dec).quantize(VAR_QUANT, rounding=ROUND_HALF_UP)
        if downside_var > D_ZERO:
            downside_dev = downside_var.sqrt()
            if downside_dev > D_ZERO:
                trade_sortino = float((mean_dec / downside_dev).quantize(MONEY_QUANT, rounding=ROUND_HALF_UP))

    recovery_factor = (
        float((net_pnl / max_dd_abs).quantize(MONEY_QUANT, rounding=ROUND_HALF_UP))
        if max_dd_abs > D_ZERO
        else None
    )
    cost_drag_pct = (
        float(((total_cost_abs * D_HUNDRED) / gross_profit).quantize(MONEY_QUANT, rounding=ROUND_HALF_UP))
        if gross_profit > D_ZERO
        else None
    )
    avg_holding_seconds = round_half_up_int(holding_sum, holding_count)
    avg_r = (
        float((sum(r_values, D_ZERO) / Decimal(len(r_values))).quantize(MONEY_QUANT, rounding=ROUND_HALF_UP))
        if r_values
        else None
    )

    return {
        "closed_trade_count": n,
        "winning_trades": winning,
        "losing_trades": losing,
        "breakeven_trades": breakeven,
        "net_pnl": money_str(net_pnl),
        "gross_profit": money_str(gross_profit),
        "gross_loss_abs": money_str(gross_loss_abs),
        "total_cost_abs": money_str(total_cost_abs),
        "win_rate_pct": win_rate_pct,
        "profit_factor": profit_factor,
        "payoff_ratio": float(payoff_ratio) if payoff_ratio is not None else None,
        "expectancy": money_str(expectancy),
        "kelly_fraction_pct": kelly_pct,
        "half_kelly_fraction_pct": half_kelly_pct,
        "trade_sharpe_ratio": trade_sharpe,
        "trade_sortino_ratio": trade_sortino,
        "cost_drag_pct": cost_drag_pct,
        "max_historical_drawdown_abs": money_str(max_dd_abs),
        "max_historical_drawdown_pct": round(max_dd_pct, 4),
        "recovery_factor": recovery_factor,
        "max_win_streak": max_win_streak,
        "max_loss_streak": max_loss_streak,
        "avg_holding_seconds": avg_holding_seconds,
        "avg_r_multiple": avg_r,
    }


# ---------------------------------------------------------------------------
# Step 4: Bootstrap Monte Carlo Equity & Drawdown Simulation
# ---------------------------------------------------------------------------
def run_monte_carlo(
    closed_trades: list[TradeRow],
    simulations: int,
    horizon: int,
    starting_equity: Decimal,
    seed: int,
) -> tuple[dict[str, Any], dict[str, Any] | None]:
    """Bootstrap Monte Carlo sampling with replacement from empirical closed-trade Net PnL.

    Returns (summary_dict, chart_payload_or_None).
    Uses exact fixed-point integer units (10^-4 currency units) for cumulative equity paths
    to avoid floating-point drift across both NumPy and stdlib engines.
    """
    if not closed_trades:
        empty_summary = {
            "engine": "numpy" if np is not None else "stdlib",
            "simulations": simulations,
            "horizon_trades": horizon,
            "starting_equity": money_str(starting_equity),
            "seed": seed,
            "empirical_sample_size": 0,
            "terminal_equity_mean": money_str(starting_equity),
            "terminal_equity_percentiles": {
                "p5": money_str(starting_equity),
                "p25": money_str(starting_equity),
                "p50": money_str(starting_equity),
                "p75": money_str(starting_equity),
                "p95": money_str(starting_equity),
            },
            "median_max_drawdown_pct": 0.0,
            "p95_max_drawdown_pct": 0.0,
            "median_max_drawdown_abs": money_str(D_ZERO),
            "p95_max_drawdown_abs": money_str(D_ZERO),
            "prob_drawdown_ge_10_pct": 0.0,
            "prob_drawdown_ge_20_pct": 0.0,
            "prob_profitable_terminal_pct": 0.0,
            "prob_ruin_pct": 0.0,
        }
        return empty_summary, None

    pnl_units = [decimal_to_units(t.realized_net_pnl) for t in closed_trades]
    start_units = decimal_to_units(starting_equity)
    max_abs_pnl = max(abs(u) for u in pnl_units)
    can_use_int64 = (abs(start_units) + max_abs_pnl * horizon) < (10**15)

    if np is not None and can_use_int64:
        rng = np.random.default_rng(seed)
        empirical = np.array(pnl_units, dtype=np.int64)
        idx = rng.integers(0, len(empirical), size=(simulations, horizon))
        sampled = empirical[idx]

        paths_units = np.empty((simulations, horizon + 1), dtype=np.int64)
        paths_units[:, 0] = start_units
        np.cumsum(sampled, axis=1, out=paths_units[:, 1:])
        paths_units[:, 1:] += start_units

        running_peaks = np.maximum.accumulate(paths_units, axis=1)
        dd_abs_units = running_peaks - paths_units
        max_dd_abs_per_path = dd_abs_units.max(axis=1)

        with np.errstate(divide="ignore", invalid="ignore"):
            dd_pct_matrix = np.where(
                running_peaks > 0,
                (dd_abs_units.astype(np.float64) / running_peaks.astype(np.float64)) * 100.0,
                100.0,
            )
        dd_pct_matrix = np.clip(dd_pct_matrix, 0.0, 100.0)
        max_dd_pct_per_path = dd_pct_matrix.max(axis=1)

        terminal_units = paths_units[:, -1]
        min_equity_units = paths_units.min(axis=1)

        p5_u, p25_u, p50_u, p75_u, p95_u = np.percentile(terminal_units, [5, 25, 50, 75, 95])
        mean_u = float(terminal_units.mean())

        med_dd_pct, p95_dd_pct = np.percentile(max_dd_pct_per_path, [50, 95])
        med_dd_abs_u, p95_dd_abs_u = np.percentile(max_dd_abs_per_path, [50, 95])

        prob_dd_10 = float(np.mean(max_dd_pct_per_path >= 10.0) * 100.0)
        prob_dd_20 = float(np.mean(max_dd_pct_per_path >= 20.0) * 100.0)
        prob_profitable = float(np.mean(terminal_units > start_units) * 100.0)
        prob_ruin = float(np.mean(min_equity_units <= 0) * 100.0)

        chart_payload: dict[str, Any] | None = None
        if plt is not None:
            band_pcts = np.percentile(paths_units, [5, 25, 50, 75, 95], axis=0) / float(SCALE_UNITS)
            sample_paths = paths_units[: min(20, simulations), :].astype(np.float64) / float(SCALE_UNITS)
            chart_payload = {
                "steps": list(range(horizon + 1)),
                "p5": band_pcts[0].tolist(),
                "p25": band_pcts[1].tolist(),
                "p50": band_pcts[2].tolist(),
                "p75": band_pcts[3].tolist(),
                "p95": band_pcts[4].tolist(),
                "sample_paths": sample_paths.tolist(),
            }

        summary = {
            "engine": "numpy",
            "simulations": simulations,
            "horizon_trades": horizon,
            "starting_equity": money_str(starting_equity),
            "seed": seed,
            "empirical_sample_size": len(closed_trades),
            "terminal_equity_mean": money_str(units_to_decimal(round(mean_u))),
            "terminal_equity_percentiles": {
                "p5": money_str(units_to_decimal(round(float(p5_u)))),
                "p25": money_str(units_to_decimal(round(float(p25_u)))),
                "p50": money_str(units_to_decimal(round(float(p50_u)))),
                "p75": money_str(units_to_decimal(round(float(p75_u)))),
                "p95": money_str(units_to_decimal(round(float(p95_u)))),
            },
            "median_max_drawdown_pct": round(float(med_dd_pct), 4),
            "p95_max_drawdown_pct": round(float(p95_dd_pct), 4),
            "median_max_drawdown_abs": money_str(units_to_decimal(round(float(med_dd_abs_u)))),
            "p95_max_drawdown_abs": money_str(units_to_decimal(round(float(p95_dd_abs_u)))),
            "prob_drawdown_ge_10_pct": round(prob_dd_10, 4),
            "prob_drawdown_ge_20_pct": round(prob_dd_20, 4),
            "prob_profitable_terminal_pct": round(prob_profitable, 4),
            "prob_ruin_pct": round(prob_ruin, 4),
        }
        return summary, chart_payload

    # Pure Python stdlib fallback (exact integer ten-thousandths arithmetic)
    rng_py = random.Random(seed)
    n_emp = len(pnl_units)
    terminal_units_list: list[float] = []
    max_dd_pct_list: list[float] = []
    max_dd_abs_list: list[float] = []
    profitable_count = 0
    dd_ge_10_count = 0
    dd_ge_20_count = 0
    ruin_count = 0

    collect_bands = plt is not None
    step_columns: list[list[float]] | None = [[] for _ in range(horizon + 1)] if collect_bands else None
    sample_paths_py: list[list[float]] = []

    for sim_idx in range(simulations):
        eq = start_units
        peak = start_units
        max_dd_abs = 0
        max_dd_pct = 0.0
        ruined = False

        path_vals: list[float] | None = [eq / SCALE_UNITS] if (collect_bands and sim_idx < 20) else None
        if step_columns is not None:
            step_columns[0].append(float(eq))

        for step in range(1, horizon + 1):
            eq += pnl_units[rng_py.randrange(n_emp)]
            if eq > peak:
                peak = eq
            dd_abs = peak - eq
            if dd_abs > max_dd_abs:
                max_dd_abs = dd_abs
            if peak > 0:
                dd_pct = min(100.0, max(0.0, (dd_abs / peak) * 100.0))
            else:
                dd_pct = 100.0
            if dd_pct > max_dd_pct:
                max_dd_pct = dd_pct
            if eq <= 0:
                ruined = True
            if step_columns is not None:
                step_columns[step].append(float(eq))
            if path_vals is not None:
                path_vals.append(eq / SCALE_UNITS)

        terminal_units_list.append(float(eq))
        max_dd_pct_list.append(max_dd_pct)
        max_dd_abs_list.append(float(max_dd_abs))

        if eq > start_units:
            profitable_count += 1
        if max_dd_pct >= 10.0:
            dd_ge_10_count += 1
        if max_dd_pct >= 20.0:
            dd_ge_20_count += 1
        if ruined:
            ruin_count += 1
        if path_vals is not None:
            sample_paths_py.append(path_vals)

    terminal_units_list.sort()
    max_dd_pct_list.sort()
    max_dd_abs_list.sort()

    mean_term_u = sum(terminal_units_list) / simulations

    chart_payload_py: dict[str, Any] | None = None
    if collect_bands and step_columns is not None:
        bands: dict[str, list[float]] = {"p5": [], "p25": [], "p50": [], "p75": [], "p95": []}
        for col in step_columns:
            col.sort()
            bands["p5"].append(linear_percentile(col, 5.0) / SCALE_UNITS)
            bands["p25"].append(linear_percentile(col, 25.0) / SCALE_UNITS)
            bands["p50"].append(linear_percentile(col, 50.0) / SCALE_UNITS)
            bands["p75"].append(linear_percentile(col, 75.0) / SCALE_UNITS)
            bands["p95"].append(linear_percentile(col, 95.0) / SCALE_UNITS)
        chart_payload_py = {
            "steps": list(range(horizon + 1)),
            **bands,
            "sample_paths": sample_paths_py,
        }

    summary = {
        "engine": "stdlib",
        "simulations": simulations,
        "horizon_trades": horizon,
        "starting_equity": money_str(starting_equity),
        "seed": seed,
        "empirical_sample_size": len(closed_trades),
        "terminal_equity_mean": money_str(units_to_decimal(round(mean_term_u))),
        "terminal_equity_percentiles": {
            "p5": money_str(units_to_decimal(round(linear_percentile(terminal_units_list, 5.0)))),
            "p25": money_str(units_to_decimal(round(linear_percentile(terminal_units_list, 25.0)))),
            "p50": money_str(units_to_decimal(round(linear_percentile(terminal_units_list, 50.0)))),
            "p75": money_str(units_to_decimal(round(linear_percentile(terminal_units_list, 75.0)))),
            "p95": money_str(units_to_decimal(round(linear_percentile(terminal_units_list, 95.0)))),
        },
        "median_max_drawdown_pct": round(linear_percentile(max_dd_pct_list, 50.0), 4),
        "p95_max_drawdown_pct": round(linear_percentile(max_dd_pct_list, 95.0), 4),
        "median_max_drawdown_abs": money_str(units_to_decimal(round(linear_percentile(max_dd_abs_list, 50.0)))),
        "p95_max_drawdown_abs": money_str(units_to_decimal(round(linear_percentile(max_dd_abs_list, 95.0)))),
        "prob_drawdown_ge_10_pct": round((dd_ge_10_count / simulations) * 100.0, 4),
        "prob_drawdown_ge_20_pct": round((dd_ge_20_count / simulations) * 100.0, 4),
        "prob_profitable_terminal_pct": round((profitable_count / simulations) * 100.0, 4),
        "prob_ruin_pct": round((ruin_count / simulations) * 100.0, 4),
    }
    return summary, chart_payload_py


# ---------------------------------------------------------------------------
# Step 5a: Optional Matplotlib Visualizations (Ocean Depths Dark Theme)
# ---------------------------------------------------------------------------
def render_charts(
    out_dir: Path,
    mc_summary: dict[str, Any],
    mc_chart: dict[str, Any] | None,
    dimensions: dict[str, list[dict[str, Any]]],
    currency: str,
) -> tuple[list[str], str | None]:
    if plt is None:
        return [], "matplotlib is not installed in this Python environment; skipped PNG rendering."

    generated: list[str] = []

    # 1. Monte Carlo Equity Fan Chart
    if mc_chart is not None:
        fig, ax = plt.subplots(figsize=(11.5, 6.2), dpi=150)
        fig.patch.set_facecolor(OCEAN_PALETTE["abyss"])
        ax.set_facecolor(OCEAN_PALETTE["hull"])

        steps = mc_chart["steps"]
        for path in mc_chart["sample_paths"]:
            ax.plot(
                steps,
                path,
                color=OCEAN_PALETTE["cashflow"],
                alpha=0.14,
                linewidth=0.85,
                zorder=1,
            )

        ax.fill_between(
            steps,
            mc_chart["p5"],
            mc_chart["p95"],
            color=OCEAN_PALETTE["harbor"],
            alpha=0.28,
            label="P5–P95 Band",
            zorder=2,
        )
        ax.fill_between(
            steps,
            mc_chart["p25"],
            mc_chart["p75"],
            color=OCEAN_PALETTE["profit"],
            alpha=0.34,
            label="P25–P75 Interquartile Band",
            zorder=3,
        )
        ax.plot(
            steps,
            mc_chart["p50"],
            color=OCEAN_PALETTE["seafoam"],
            linewidth=2.4,
            label="P50 Median Path",
            zorder=4,
        )
        ax.plot(
            steps,
            mc_chart["p95"],
            color=OCEAN_PALETTE["profit"],
            linewidth=1.1,
            linestyle=":",
            alpha=0.85,
            zorder=4,
        )
        ax.plot(
            steps,
            mc_chart["p5"],
            color=OCEAN_PALETTE["loss"],
            linewidth=1.1,
            linestyle=":",
            alpha=0.85,
            zorder=4,
        )

        start_eq = float(Decimal(mc_summary["starting_equity"]))
        ax.axhline(
            start_eq,
            color=OCEAN_PALETTE["amber"],
            linestyle="--",
            linewidth=1.2,
            alpha=0.85,
            label=f"Starting Equity ({money_display(mc_summary['starting_equity'], currency)})",
            zorder=3,
        )

        last_x = steps[-1]
        pcts = mc_summary["terminal_equity_percentiles"]
        for label_txt, y_val, col in (
            (f"P95: {money_display(pcts['p95'], currency)}", mc_chart["p95"][-1], OCEAN_PALETTE["profit"]),
            (f"P50: {money_display(pcts['p50'], currency)}", mc_chart["p50"][-1], OCEAN_PALETTE["seafoam"]),
            (f"P5: {money_display(pcts['p5'], currency)}", mc_chart["p5"][-1], OCEAN_PALETTE["loss"]),
        ):
            ax.annotate(
                label_txt,
                xy=(last_x, y_val),
                xytext=(6, 0),
                textcoords="offset points",
                color=col,
                fontsize=8.5,
                fontweight="bold",
                va="center",
            )

        ax.set_title(
            "Meridian Ledger — Bootstrap Monte Carlo Equity Fan",
            color=OCEAN_PALETTE["cream"],
            fontsize=13.5,
            fontweight="bold",
            loc="left",
            pad=22,
        )
        subtitle = (
            f"{mc_summary['simulations']:,} paths × {mc_summary['horizon_trades']} trades | "
            f"Seed {mc_summary['seed']} | "
            f"P(Profit): {mc_summary['prob_profitable_terminal_pct']:.1f}% | "
            f"P(DD ≥ 20%): {mc_summary['prob_drawdown_ge_20_pct']:.1f}% | "
            f"Median Max DD: {mc_summary['median_max_drawdown_pct']:.1f}%"
        )
        ax.text(
            0.0,
            1.02,
            subtitle,
            transform=ax.transAxes,
            color=OCEAN_PALETTE["mist"],
            fontsize=9.2,
            va="bottom",
        )
        ax.set_xlabel("Simulated Future Trade #", color=OCEAN_PALETTE["mist"], fontsize=10)
        ax.set_ylabel(f"Account Equity ({currency})", color=OCEAN_PALETTE["mist"], fontsize=10)
        ax.set_xlim(0, last_x * 1.18)
        ax.grid(color=OCEAN_PALETTE["hairline"], linestyle="-", linewidth=0.7, alpha=0.7)
        ax.tick_params(colors=OCEAN_PALETTE["mist"], labelsize=9)
        for spine in ax.spines.values():
            spine.set_color(OCEAN_PALETTE["hairline"])

        legend = ax.legend(
            loc="upper left",
            facecolor=OCEAN_PALETTE["deck"],
            edgecolor=OCEAN_PALETTE["hairline"],
            labelcolor=OCEAN_PALETTE["cream"],
            fontsize=8.8,
        )
        legend.get_frame().set_alpha(0.92)

        fan_path = out_dir / "monte_carlo_equity_fan.png"
        fig.tight_layout()
        fig.savefig(fan_path, facecolor=fig.get_facecolor(), dpi=150, bbox_inches="tight")
        plt.close(fig)
        generated.append(fan_path.name)

    # 2. Diverging Horizontal Bar Chart: Session & Symbol Attribution
    sessions = dimensions.get("by_session", [])
    symbols = dimensions.get("by_symbol", [])[:10]
    if sessions or symbols:
        fig, (ax_sess, ax_sym) = plt.subplots(1, 2, figsize=(13.2, 5.6), dpi=150)
        fig.patch.set_facecolor(OCEAN_PALETTE["abyss"])

        def draw_diverging_panel(ax: Any, rows: list[dict[str, Any]], title: str) -> None:
            ax.set_facecolor(OCEAN_PALETTE["hull"])
            if not rows:
                ax.text(
                    0.5,
                    0.5,
                    "No closed trades",
                    ha="center",
                    va="center",
                    color=OCEAN_PALETTE["mist"],
                    transform=ax.transAxes,
                )
                ax.set_title(title, color=OCEAN_PALETTE["cream"], fontsize=11.5, fontweight="bold")
                return

            ordered = list(reversed(rows))
            labels = [f"{r['key']} ({r['trade_count']})" for r in ordered]
            values = [float(Decimal(r["net_pnl"])) for r in ordered]
            colors = [
                OCEAN_PALETTE["profit"] if v >= 0.0 else OCEAN_PALETTE["loss"] for v in values
            ]

            y_pos = list(range(len(ordered)))
            ax.barh(y_pos, values, color=colors, height=0.62, edgecolor="none", zorder=3)
            ax.axvline(0.0, color=OCEAN_PALETTE["slate_muted"], linewidth=1.0, zorder=4)

            max_abs = max((abs(v) for v in values), default=1.0) or 1.0
            pad = max_abs * 0.03
            ax.set_xlim(-max_abs * 1.48, max_abs * 1.48)

            for idx_bar, (val, row_rec) in enumerate(zip(values, ordered)):
                offset = pad if val >= 0 else -pad
                ha = "left" if val >= 0 else "right"
                ax.text(
                    val + offset,
                    idx_bar,
                    f"{money_display(row_rec['net_pnl'], currency)} ({row_rec['win_rate_pct']:.0f}%)",
                    va="center",
                    ha=ha,
                    color=OCEAN_PALETTE["cream"],
                    fontsize=8.3,
                )

            ax.set_yticks(y_pos)
            ax.set_yticklabels(labels, color=OCEAN_PALETTE["cream"], fontsize=9)
            ax.set_xlabel(f"Net Realized PnL ({currency})", color=OCEAN_PALETTE["mist"], fontsize=9.5)
            ax.set_title(title, color=OCEAN_PALETTE["cream"], fontsize=11.5, fontweight="bold", loc="left", pad=10)
            ax.grid(axis="x", color=OCEAN_PALETTE["hairline"], linestyle="-", linewidth=0.7, alpha=0.7, zorder=1)
            ax.tick_params(axis="x", colors=OCEAN_PALETTE["mist"], labelsize=8.8)
            for spine in ax.spines.values():
                spine.set_color(OCEAN_PALETTE["hairline"])

        draw_diverging_panel(ax_sess, sessions, "Net PnL by Trading Session")
        draw_diverging_panel(ax_sym, symbols, "Net PnL by Symbol (Top 10)")

        fig.suptitle(
            "Meridian Ledger — Session & Symbol Performance Attribution",
            color=OCEAN_PALETTE["cream"],
            fontsize=13.5,
            fontweight="bold",
            y=1.01,
        )
        attr_path = out_dir / "session_attribution.png"
        fig.tight_layout()
        fig.savefig(attr_path, facecolor=fig.get_facecolor(), dpi=150, bbox_inches="tight")
        plt.close(fig)
        generated.append(attr_path.name)

    return generated, None


# ---------------------------------------------------------------------------
# Step 5b: Executive Markdown Report Generator
# ---------------------------------------------------------------------------
def _fmt_ratio(value: float | None, suffix: str = "") -> str:
    if value is None:
        return "N/A"
    return f"{value:.2f}{suffix}"


def _render_dimension_table(rows: list[dict[str, Any]], label_col: str, currency: str) -> list[str]:
    if not rows:
        return ["_No closed trades available._", ""]
    lines = [
        f"| {label_col} | Trades | Win Rate | Net PnL | Profit Factor | Expectancy | Total Cost | Avg Hold (min) |",
        "|---|---:|---:|---:|---:|---:|---:|---:|",
    ]
    for r in rows:
        hold_min = r["avg_holding_seconds"] / 60.0
        lines.append(
            f"| `{r['key']}` | {r['trade_count']} | {r['win_rate_pct']:.1f}% | "
            f"{money_display(r['net_pnl'], currency)} | {_fmt_ratio(r['profit_factor'])} | "
            f"{money_display(r['expectancy'], currency)} | {money_display(r['total_cost_abs'], currency)} | "
            f"{hold_min:.1f} |"
        )
    lines.append("")
    return lines


def _synthesize_insights(summary: dict[str, Any], currency: str) -> list[str]:
    insights: list[str] = []
    q = summary["quant_metrics"]
    dims = summary["dimensions"]
    anom = summary["behavioral_anomalies"]
    mc = summary["monte_carlo"]
    dq = summary["data_quality"]

    if q["closed_trade_count"] == 0:
        return ["- No closed trades found in input dataset; import closed history to generate actionable edge diagnostics."]

    sessions = dims.get("by_session", [])
    if sessions:
        best_sess = max(sessions, key=lambda s: Decimal(s["net_pnl"]))
        worst_sess = min(sessions, key=lambda s: Decimal(s["net_pnl"]))
        insights.append(
            f"- **Session Edge Concentration:** `{best_sess['key']}` leads performance at "
            f"**{money_display(best_sess['net_pnl'], currency)}** ({best_sess['win_rate_pct']:.1f}% win rate across "
            f"{best_sess['trade_count']} trades), whereas `{worst_sess['key']}` is the weakest session at "
            f"**{money_display(worst_sess['net_pnl'], currency)}** ({worst_sess['win_rate_pct']:.1f}% win rate)."
        )

    symbols = dims.get("by_symbol", [])
    if len(symbols) >= 2:
        top_sym = symbols[0]
        bot_sym = symbols[-1]
        insights.append(
            f"- **Instrument Attribution:** `{top_sym['key']}` contributed "
            f"**{money_display(top_sym['net_pnl'], currency)}** ({top_sym['trade_count']} trades), while "
            f"`{bot_sym['key']}` dragged performance by **{money_display(bot_sym['net_pnl'], currency)}**."
        )

    rev = anom["revenge_trading"]
    if rev["count"] > 0:
        rev_pnl = Decimal(rev["revenge_net_pnl"])
        impact_verb = "cost" if rev_pnl < D_ZERO else "generated"
        insights.append(
            f"- **Revenge Trading Leak (<= 15m post-loss):** {rev['count']} flagged trades "
            f"({rev['pct_of_closed_trades']:.1f}% of closed trades) {impact_verb} "
            f"**{money_display(rev['revenge_net_pnl'], currency)}** "
            f"(win rate {_fmt_ratio(rev['revenge_win_rate_pct'], '%')} vs "
            f"{_fmt_ratio(rev['non_revenge_win_rate_pct'], '%')} on disciplined entries). "
            f"Enforcing a mandatory 15-minute cooldown after every stop-out directly protects expectancy."
        )

    spikes = anom["lot_size_spikes"]
    if spikes["count"] > 0:
        insights.append(
            f"- **Position-Sizing Discipline (Z ≥ 2.0):** {spikes['count']} lot-size spikes produced "
            f"**{money_display(spikes['lot_spike_net_pnl'], currency)}** "
            f"({_fmt_ratio(spikes['lot_spike_win_rate_pct'], '%')} win rate). "
            f"Capping per-trade risk near Half-Kelly ({_fmt_ratio(q['half_kelly_fraction_pct'], '%')}) "
            f"reduces left-tail drawdown variance."
        )

    if q["cost_drag_pct"] is not None:
        insights.append(
            f"- **Execution Cost Drag:** Commissions, swaps, and fees totaled "
            f"**{money_display(q['total_cost_abs'], currency)}**, consuming "
            f"**{q['cost_drag_pct']:.2f}%** of gross profit."
        )

    if dq["journal_completeness_pct"] < 90.0:
        insights.append(
            f"- **Journal Tag Coverage:** {dq['journal_completeness_pct']:.1f}% of closed trades carry "
            f"strategy/emotion metadata; tagging remaining untagged setups improves behavioral attribution."
        )

    insights.append(
        f"- **Monte Carlo Risk Posture ({mc['simulations']:,} × {mc['horizon_trades']}-trade bootstrap):** "
        f"Median terminal equity projects to **{money_display(mc['terminal_equity_percentiles']['p50'], currency)}** "
        f"({mc['prob_profitable_terminal_pct']:.1f}% profitable paths) with a **{mc['prob_drawdown_ge_20_pct']:.1f}%** "
        f"probability of experiencing a ≥20% drawdown (P95 Max DD: {mc['p95_max_drawdown_pct']:.1f}%)."
    )

    return insights


def render_markdown_report(summary: dict[str, Any], currency: str) -> str:
    eng = summary["engine"]
    dq = summary["data_quality"]
    q = summary["quant_metrics"]
    dims = summary["dimensions"]
    anom = summary["behavioral_anomalies"]
    mc = summary["monte_carlo"]
    charts = summary["charts"]

    accounts = ", ".join(dq["account_context"]["account_names"]) or "Unknown Account"
    date_start = dq["date_range_utc"]["earliest_opened_at_utc"] or "N/A"
    date_end = dq["date_range_utc"]["latest_closed_at_utc"] or "N/A"

    lines: list[str] = [
        "# Meridian Ledger — Gold Data Intelligence Report",
        "",
        f"- **Generated (UTC):** `{summary['generated_at_utc']}`",
        f"- **Source Dataset:** `{summary['input_file']}`",
        f"- **Account(s):** {accounts} ({currency})",
        f"- **Coverage Window (UTC):** `{date_start}` → `{date_end}`",
        f"- **Analytics Engines:** SQL=`{eng['sql_engine']}`, DataFrame=`{eng['dataframe_engine']}`, "
        f"Monte Carlo=`{eng['monte_carlo_engine']}`, Charts=`{eng['chart_engine']}` "
        f"(Python `{eng['python_version']}`)",
        "",
        "## 1. Executive Quantitative Scorecard",
        "",
        "| Metric | Value |",
        "|---|---:|",
        f"| Closed Trades (W / L / BE) | {q['closed_trade_count']} ({q['winning_trades']} / {q['losing_trades']} / {q['breakeven_trades']}) |",
        f"| Net Realized PnL | **{money_display(q['net_pnl'], currency)}** |",
        f"| Gross Profit / Gross Loss | {money_display(q['gross_profit'], currency)} / {money_display(money_str(-Decimal(q['gross_loss_abs'])), currency)} |",
        f"| Win Rate | {q['win_rate_pct']:.2f}% |",
        f"| Profit Factor | {_fmt_ratio(q['profit_factor'])} |",
        f"| Payoff Ratio (Avg Win / Avg Loss) | {_fmt_ratio(q['payoff_ratio'])} |",
        f"| Expectancy per Trade | {money_display(q['expectancy'], currency)} |",
        f"| Kelly % / Half-Kelly % | {_fmt_ratio(q['kelly_fraction_pct'], '%')} / {_fmt_ratio(q['half_kelly_fraction_pct'], '%')} |",
        f"| Trade Sharpe / Trade Sortino | {_fmt_ratio(q['trade_sharpe_ratio'])} / {_fmt_ratio(q['trade_sortino_ratio'])} |",
        f"| Total Cost / Cost Drag % | {money_display(q['total_cost_abs'], currency)} / {_fmt_ratio(q['cost_drag_pct'], '%')} |",
        f"| Max Historical Drawdown | {money_display(q['max_historical_drawdown_abs'], currency)} ({q['max_historical_drawdown_pct']:.2f}%) |",
        f"| Recovery Factor | {_fmt_ratio(q['recovery_factor'])} |",
        f"| Max Win / Loss Streaks | {q['max_win_streak']} / {q['max_loss_streak']} |",
        f"| Average R-Multiple | {_fmt_ratio(q['avg_r_multiple'], 'R')} |",
        "",
        "## 2. Schema & Data Quality Audit",
        "",
        "| Check | Result |",
        "|---|---|",
        f"| 33-Column Gold Contract | {'PASS' if dq['schema_valid'] else 'FAIL'} ({dq['actual_column_count']}/{dq['expected_column_count']} columns, exact order: `{dq['exact_header_order_match']}`) |",
        f"| Total Rows / Closed Trades / Non-Closed | {dq['total_rows']} / {dq['closed_rows']} / {dq['non_closed_rows']} |",
        f"| Status Breakdown | `{json.dumps(dq['status_breakdown'])}` |",
        f"| Duplicate `trade_id` Count | {dq['duplicate_trade_id_count']} |",
        f"| Null Timestamps (`opened_at_utc` / `closed_at_utc`) | {dq['null_opened_at_utc_count']} / {dq['null_closed_at_utc_count']} |",
        f"| Journal Tag Completeness (Closed Trades) | {dq['journal_tagged_closed_count']}/{dq['closed_rows']} ({dq['journal_completeness_pct']:.1f}%) |",
        "",
        "## 3. Multi-Dimensional Performance Attribution",
        "",
        "### By Trading Session",
        "",
        *_render_dimension_table(dims["by_session"], "Session", currency),
        "### By Symbol",
        "",
        *_render_dimension_table(dims["by_symbol"], "Symbol", currency),
        "### By Strategy Tag",
        "",
        *_render_dimension_table(dims["by_strategy"], "Strategy", currency),
        "### By Emotion Tag",
        "",
        *_render_dimension_table(dims["by_emotion"], "Emotion", currency),
        "### By Holding Duration Bucket",
        "",
        *_render_dimension_table(dims["by_holding_bucket"], "Holding Bucket", currency),
        "### Behavioral Cohort Matrix (Top Strategy × Emotion Pairs)",
        "",
        *(
            [
                "| Strategy | Emotion | Trades | Win Rate | Net PnL | Expectancy |",
                "|---|---|---:|---:|---:|---:|",
                *[
                    f"| `{c['strategy_tag']}` | `{c['emotion_tag']}` | {c['trade_count']} | "
                    f"{c['win_rate_pct']:.1f}% | {money_display(c['net_pnl'], currency)} | "
                    f"{money_display(c['expectancy'], currency)} |"
                    for c in dims.get("by_strategy_emotion", [])[:12]
                ],
                "",
            ]
            if dims.get("by_strategy_emotion")
            else ["_No closed trades available._", ""]
        ),
        "## 4. Behavioral Anomaly Audit",
        "",
    ]

    rev = anom["revenge_trading"]
    spk = anom["lot_size_spikes"]
    otd = anom["overtrading_days"]

    flagged_local_str = (
        ", ".join(f"`{d['date_local']}` ({d['trade_count']})" for d in otd["flagged_dates"])
        if otd["flagged_dates"]
        else "None"
    )
    lines.extend(
        [
            "| Anomaly Pattern | Flagged Count | Share / Threshold | Flagged Net PnL | Baseline / Comparison |",
            "|---|---:|---|---:|---|",
            f"| **Revenge Trading** (latest prior closed, ≤{rev['window_minutes']}m after loss) | {rev['count']} | {rev['pct_of_closed_trades']:.1f}% of closed | "
            f"{money_display(rev['revenge_net_pnl'], currency)} | Non-revenge: {money_display(rev['non_revenge_net_pnl'], currency)} "
            f"(WR {_fmt_ratio(rev['revenge_win_rate_pct'], '%')} vs {_fmt_ratio(rev['non_revenge_win_rate_pct'], '%')}) |",
            f"| **Lot-Size Spikes** (Per-symbol Z ≥ {spk['z_threshold']:.1f}, min n={spk['min_sample_size']}) | {spk['count']} | {spk['pct_of_closed_trades']:.1f}% of closed | "
            f"{money_display(spk['lot_spike_net_pnl'], currency)} | Non-spike: {money_display(spk['non_spike_net_pnl'], currency)} "
            f"(WR {_fmt_ratio(spk['lot_spike_win_rate_pct'], '%')}) |",
            f"| **Overtrading Days** (> max(4, 2× median), local TZ) | {otd['count']} day(s) | > {otd['threshold_gt']:.1f} trades/day (median {otd['median_daily_trades']:.1f}, {otd['active_trading_days']} active days) | "
            f"{money_display(otd['overtrading_net_pnl'], currency)} | Flagged local dates: {flagged_local_str} |",
            "",
        ]
    )

    if rev["samples"]:
        lines.extend(
            [
                "#### Top Flagged Revenge Trades",
                "",
                "| Trade ID | Symbol | Opened (UTC) | Mins After Loss | Prior PnL | Trade PnL |",
                "|---|---|---|---:|---:|---:|",
            ]
        )
        for s in rev["samples"][:5]:
            lines.append(
                f"| `{s['trade_id']}` | `{s['symbol']}` | `{s['opened_at_utc']}` | "
                f"{s['minutes_after_loss']:.2f} | {money_display(s['previous_net_pnl'], currency)} | "
                f"{money_display(s['realized_net_pnl'], currency)} |"
            )
        lines.append("")

    if spk["samples"]:
        lines.extend(
            [
                "#### Top Flagged Lot-Size Spikes",
                "",
                "| Trade ID | Symbol | Opened (UTC) | Opened Vol | Symbol Mean Vol | Z-Score | Trade PnL |",
                "|---|---|---|---:|---:|---:|---:|",
            ]
        )
        for s in spk["samples"][:5]:
            lines.append(
                f"| `{s['trade_id']}` | `{s['symbol']}` | `{s['opened_at_utc']}` | "
                f"{s['opened_volume']} | {s['baseline_mean_volume']:.4f} | {s['z_score']:.2f} | "
                f"{money_display(s['realized_net_pnl'], currency)} |"
            )
        lines.append("")

    pcts = mc["terminal_equity_percentiles"]
    lines.extend(
        [
            "## 5. Bootstrap Monte Carlo Equity & Drawdown Simulation",
            "",
            f"Simulated **{mc['simulations']:,}** independent paths of **{mc['horizon_trades']}** trades "
            f"sampled with replacement from **{mc['empirical_sample_size']}** closed trades "
            f"(starting equity **{money_display(mc['starting_equity'], currency)}**, seed `{mc['seed']}`, "
            f"engine `{mc['engine']}`).",
            "",
            "| Percentile / Risk Metric | Projected Value |",
            "|---|---:|",
            f"| P5 Terminal Equity (Downside Tail) | {money_display(pcts['p5'], currency)} |",
            f"| P25 Terminal Equity | {money_display(pcts['p25'], currency)} |",
            f"| **P50 Median Terminal Equity** | **{money_display(pcts['p50'], currency)}** |",
            f"| P75 Terminal Equity | {money_display(pcts['p75'], currency)} |",
            f"| P95 Terminal Equity (Upside Tail) | {money_display(pcts['p95'], currency)} |",
            f"| Mean Terminal Equity | {money_display(mc['terminal_equity_mean'], currency)} |",
            f"| Median Max Drawdown | {mc['median_max_drawdown_pct']:.2f}% ({money_display(mc['median_max_drawdown_abs'], currency)}) |",
            f"| P95 Max Drawdown | {mc['p95_max_drawdown_pct']:.2f}% ({money_display(mc['p95_max_drawdown_abs'], currency)}) |",
            f"| Probability of ≥ 10% Drawdown | {mc['prob_drawdown_ge_10_pct']:.2f}% |",
            f"| Probability of ≥ 20% Drawdown | {mc['prob_drawdown_ge_20_pct']:.2f}% |",
            f"| Probability of Profitable Terminal Equity | {mc['prob_profitable_terminal_pct']:.2f}% |",
            f"| Probability of Account Ruin (Equity ≤ 0) | {mc['prob_ruin_pct']:.2f}% |",
            "",
            "## 6. Actionable Insights & Risk Recommendations",
            "",
            *_synthesize_insights(summary, currency),
            "",
            "## 7. Visualizations",
            "",
        ]
    )

    if charts["generated"]:
        for fname in charts["generated"]:
            lines.append(f"- Rendered `{fname}`")
    else:
        lines.append(f"- _{charts['skipped_reason']}_")
    lines.append("")

    return "\n".join(lines)


# ---------------------------------------------------------------------------
# CLI entrypoint
# ---------------------------------------------------------------------------
def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Run Gold-layer SQL attribution, behavioral audit, and Monte Carlo simulation on Meridian Ledger trade exports."
    )
    parser.add_argument(
        "--input",
        required=True,
        help="Path to Gold CSV exported from /api/v1/intelligence/accounts/{id}/export?format=csv or sample_gold_trades.csv",
    )
    parser.add_argument(
        "--out-dir",
        default="data-intelligence/output",
        help="Output directory for JSON summary, Markdown report, and PNG charts (default: data-intelligence/output)",
    )
    parser.add_argument(
        "--simulations",
        type=int,
        default=1000,
        help="Number of Monte Carlo bootstrap paths (default: 1000)",
    )
    parser.add_argument(
        "--horizon",
        type=int,
        default=100,
        help="Future trades per simulated Monte Carlo path (default: 100)",
    )
    parser.add_argument(
        "--starting-equity",
        default="10000.0",
        help="Starting account equity as a decimal string (default: 10000.0)",
    )
    parser.add_argument(
        "--seed",
        type=int,
        default=42,
        help="Random seed for reproducible Monte Carlo simulation (default: 42)",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)

    if args.simulations < 1:
        print("Error: --simulations must be >= 1", file=sys.stderr)
        return 2
    if args.horizon < 1:
        print("Error: --horizon must be >= 1", file=sys.stderr)
        return 2
    try:
        starting_equity = Decimal(str(args.starting_equity))
    except InvalidOperation:
        print(f"Error: invalid --starting-equity value: {args.starting_equity}", file=sys.stderr)
        return 2
    if starting_equity <= D_ZERO:
        print("Error: --starting-equity must be > 0", file=sys.stderr)
        return 2

    input_path = Path(args.input)
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    engine_info = build_engine_info()
    try:
        _, closed_trades, quality_audit = load_and_audit_csv(input_path)
    except (FileNotFoundError, ValueError) as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 1

    currencies = quality_audit["account_context"]["currencies"]
    primary_currency = currencies[0] if currencies else "USD"

    if duckdb is not None:
        dimensions, anomalies = run_duckdb_analytics(input_path, closed_trades)
    else:
        dimensions, anomalies = run_stdlib_analytics(closed_trades)

    strategy_emotion_cohorts = compute_strategy_emotion_cohorts(closed_trades)
    dimensions["by_strategy_emotion"] = strategy_emotion_cohorts

    quant_metrics = compute_quant_metrics(closed_trades, starting_equity)
    mc_summary, mc_chart = run_monte_carlo(
        closed_trades=closed_trades,
        simulations=args.simulations,
        horizon=args.horizon,
        starting_equity=starting_equity,
        seed=args.seed,
    )

    charts_generated, charts_skipped_reason = render_charts(
        out_dir=out_dir,
        mc_summary=mc_summary,
        mc_chart=mc_chart,
        dimensions=dimensions,
        currency=primary_currency,
    )

    summary: dict[str, Any] = {
        "generated_at_utc": format_utc_iso(datetime.now(timezone.utc)),
        "input_file": str(input_path),
        "parameters": {
            "simulations": args.simulations,
            "horizon": args.horizon,
            "starting_equity": money_str(starting_equity),
            "seed": args.seed,
        },
        "engine": engine_info,
        "data_quality": quality_audit,
        "quant_metrics": quant_metrics,
        "dimensions": dimensions,
        "behavioral_anomalies": anomalies,
        "monte_carlo": mc_summary,
        "charts": {
            "generated": charts_generated,
            "skipped_reason": charts_skipped_reason,
        },
    }

    summary_json_path = out_dir / "intelligence_summary.json"
    summary_json_path.write_text(json.dumps(summary, indent=2) + "\n", encoding="utf-8")

    report_md = render_markdown_report(summary, primary_currency)
    report_md_path = out_dir / "intelligence_report.md"
    report_md_path.write_text(report_md, encoding="utf-8")

    # Concise CLI stdout summary
    print(f"[Meridian Intelligence] Input: {input_path}")
    print(
        f"[Meridian Intelligence] Engines: sql={engine_info['sql_engine']}, "
        f"df={engine_info['dataframe_engine']}, mc={engine_info['monte_carlo_engine']}, "
        f"charts={engine_info['chart_engine']}"
    )
    print(
        f"[Meridian Intelligence] Trades: {quality_audit['closed_rows']} closed / "
        f"{quality_audit['total_rows']} total | Net PnL: {money_display(quant_metrics['net_pnl'], primary_currency)} | "
        f"Win Rate: {quant_metrics['win_rate_pct']:.2f}% | PF: {_fmt_ratio(quant_metrics['profit_factor'])}"
    )
    print(
        f"[Meridian Intelligence] Anomalies: revenge={anomalies['revenge_trading']['count']} "
        f"({money_display(anomalies['revenge_trading']['revenge_net_pnl'], primary_currency)}), "
        f"lot_spikes={anomalies['lot_size_spikes']['count']} "
        f"({money_display(anomalies['lot_size_spikes']['lot_spike_net_pnl'], primary_currency)}), "
        f"overtrading_days={anomalies['overtrading_days']['count']}"
    )
    pcts = mc_summary["terminal_equity_percentiles"]
    print(
        f"[Meridian Intelligence] Monte Carlo ({args.simulations}x{args.horizon}, seed={args.seed}): "
        f"P5={money_display(pcts['p5'], primary_currency)} | "
        f"P50={money_display(pcts['p50'], primary_currency)} | "
        f"P95={money_display(pcts['p95'], primary_currency)} | "
        f"P(DD>=10%)={mc_summary['prob_drawdown_ge_10_pct']:.1f}% | "
        f"P(DD>=20%)={mc_summary['prob_drawdown_ge_20_pct']:.1f}% | "
        f"P(Profit)={mc_summary['prob_profitable_terminal_pct']:.1f}%"
    )
    print(f"[Meridian Intelligence] Wrote: {summary_json_path}")
    print(f"[Meridian Intelligence] Wrote: {report_md_path}")
    if charts_generated:
        print(f"[Meridian Intelligence] Charts: {', '.join(charts_generated)}")
    elif charts_skipped_reason:
        print(f"[Meridian Intelligence] Note: {charts_skipped_reason}")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
