#!/usr/bin/env python3
"""
Deterministic Data Intelligence Demo Dataset Generator & MT5 Seed CLI.

Generates 84 realistic CLOSED MT5 trades (plus 3 BALANCE cashflow deals and 8
multi-deal partial-close positions = 179 Bronze deals) spanning 45 calendar days
with intentional behavioral and session patterns for the Meridian Quant Data
Intelligence Workbench.

Uses Python 3 Standard Library ONLY (zero third-party pip packages required).

Modes:
  1. Offline Gold CSV export (exact 33-column vw_gold_trade_fact schema):
     python3 fixtures/mt5/seed_intelligence_demo.py \\
       --export-sample-csv data-intelligence/sample_data/sample_gold_trades.csv

  2. Live API seed against local backend:
     python3 fixtures/mt5/seed_intelligence_demo.py \\
       --api-base http://localhost:8080 \\
       --email intel.demo@tradingjournal.local
"""

from __future__ import annotations

import argparse
import csv
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta, timezone
from decimal import Decimal, ROUND_HALF_UP
import json
import os
from pathlib import Path
import random
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid


# ---------------------------------------------------------------------------
# Constants & Canonical Contracts
# ---------------------------------------------------------------------------

SEED = 42

ACCOUNT_NAME = "Meridian Quant Demo"
BROKER_NAME = "IC Markets"
MT5_SERVER = "ICMarketsSC-Demo"
MT5_LOGIN = "50998877"
MT5_LOGIN_MASKED = "****8877"
ACCOUNT_CURRENCY = "USD"
ACCOUNT_TIMEZONE = "Asia/Bangkok"
BANGKOK_TZ = timezone(timedelta(hours=7))
INITIAL_BALANCE = Decimal("10000.0000")
MID_DEPOSIT_AMOUNT = Decimal("2500.0000")
WITHDRAWAL_AMOUNT = Decimal("-1000.0000")
ACCOUNT_MARGIN_MODE = "HEDGING"
SERVER_UTC_OFFSET_SEC = 7200
EA_VERSION = "1.0.1"

Q4 = Decimal("0.0001")
Q8 = Decimal("0.00000001")
Q2 = Decimal("0.01")
ZERO4 = Decimal("0.0000")
ZERO8 = Decimal("0.00000000")

# Exact 33-column CSV header matching DataIntelligenceService.CSV_HEADER
CSV_HEADER: tuple[str, ...] = (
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
)


@dataclass(frozen=True)
class SymbolSpec:
    symbol: str
    base_price: Decimal
    price_range: Decimal
    tick_size: Decimal
    contract_size: Decimal
    commission_per_lot_side: Decimal
    fee_per_lot_round_turn: Decimal
    is_jpy_quote: bool = False


SYMBOL_SPECS: dict[str, SymbolSpec] = {
    "XAUUSD": SymbolSpec(
        symbol="XAUUSD",
        base_price=Decimal("2655.00"),
        price_range=Decimal("55.00"),
        tick_size=Decimal("0.01"),
        contract_size=Decimal("100"),
        commission_per_lot_side=Decimal("3.50"),
        fee_per_lot_round_turn=Decimal("0.40"),
    ),
    "EURUSD": SymbolSpec(
        symbol="EURUSD",
        base_price=Decimal("1.08450"),
        price_range=Decimal("0.01400"),
        tick_size=Decimal("0.00001"),
        contract_size=Decimal("100000"),
        commission_per_lot_side=Decimal("3.50"),
        fee_per_lot_round_turn=Decimal("0.00"),
    ),
    "GBPUSD": SymbolSpec(
        symbol="GBPUSD",
        base_price=Decimal("1.27400"),
        price_range=Decimal("0.01600"),
        tick_size=Decimal("0.00001"),
        contract_size=Decimal("100000"),
        commission_per_lot_side=Decimal("3.50"),
        fee_per_lot_round_turn=Decimal("0.00"),
    ),
    "USDJPY": SymbolSpec(
        symbol="USDJPY",
        base_price=Decimal("152.400"),
        price_range=Decimal("2.600"),
        tick_size=Decimal("0.001"),
        contract_size=Decimal("100000"),
        commission_per_lot_side=Decimal("3.50"),
        fee_per_lot_round_turn=Decimal("0.00"),
        is_jpy_quote=True,
    ),
    "US100": SymbolSpec(
        symbol="US100",
        base_price=Decimal("20420.00"),
        price_range=Decimal("420.00"),
        tick_size=Decimal("0.25"),
        contract_size=Decimal("20"),
        commission_per_lot_side=Decimal("2.50"),
        fee_per_lot_round_turn=Decimal("0.60"),
    ),
}

BASELINE_LOTS: tuple[Decimal, ...] = (
    Decimal("0.1000"),
    Decimal("0.1200"),
    Decimal("0.1500"),
    Decimal("0.1800"),
    Decimal("0.2000"),
)


@dataclass(frozen=True)
class DealRecord:
    external_deal_ticket: str
    external_order_ticket: str | None
    external_position_id: str | None
    symbol: str | None
    deal_type: str
    entry_type: str
    volume: Decimal
    price: Decimal
    profit: Decimal
    commission: Decimal
    swap: Decimal
    fee: Decimal
    magic_number: str
    reason: str
    comment: str
    deal_time_utc: datetime
    deal_time_msc: int

    def to_sync_payload(self) -> dict[str, object]:
        return {
            "externalDealTicket": self.external_deal_ticket,
            "externalOrderTicket": self.external_order_ticket,
            "externalPositionId": self.external_position_id,
            "symbol": self.symbol,
            "dealType": self.deal_type,
            "entryType": self.entry_type,
            "volume": fmt_dec(self.volume, Q4),
            "price": fmt_dec(self.price, Q8),
            "profit": fmt_dec(self.profit, Q4),
            "commission": fmt_dec(self.commission, Q4),
            "swap": fmt_dec(self.swap, Q4),
            "fee": fmt_dec(self.fee, Q4),
            "magicNumber": self.magic_number,
            "reason": self.reason,
            "comment": self.comment,
            "dealTimeMsc": self.deal_time_msc,
        }


@dataclass(frozen=True)
class TradeRecord:
    trade_id: str
    trading_account_id: str
    mt5_position_id: str
    symbol: str
    direction: str
    status: str
    opened_at_utc: datetime
    closed_at_utc: datetime
    opened_volume: Decimal
    closed_volume: Decimal
    avg_entry_price: Decimal
    avg_exit_price: Decimal
    realized_gross_pnl: Decimal
    commission_total: Decimal
    swap_total: Decimal
    fee_total: Decimal
    realized_net_pnl: Decimal
    initial_risk_amount: Decimal | None
    r_multiple: Decimal | None
    strategy_tag: str | None
    emotion_tag: str | None
    mistake_tags: str | None
    journal_notes: str | None
    rating: int | None
    is_partial_close: bool
    is_revenge_intended: bool
    is_lot_spike_intended: bool
    deals: tuple[DealRecord, ...]

    @property
    def is_journal_tagged(self) -> bool:
        return bool(
            (self.strategy_tag and self.strategy_tag.strip())
            or (self.emotion_tag and self.emotion_tag.strip())
        )

    @property
    def total_cost_abs(self) -> Decimal:
        return (
            abs(self.commission_total) + abs(self.swap_total) + abs(self.fee_total)
        ).quantize(Q4, rounding=ROUND_HALF_UP)

    @property
    def trading_session(self) -> str:
        return classify_session(self.opened_at_utc)

    @property
    def holding_duration_sec(self) -> int:
        return max(0, int((self.closed_at_utc - self.opened_at_utc).total_seconds()))

    @property
    def holding_bucket(self) -> str:
        return classify_holding_bucket(self.opened_at_utc, self.closed_at_utc)

    @property
    def outcome(self) -> str:
        if self.realized_net_pnl > Decimal("0"):
            return "WIN"
        if self.realized_net_pnl < Decimal("0"):
            return "LOSS"
        return "BREAKEVEN"

    def to_csv_row(self) -> list[str]:
        return [
            self.trade_id,
            self.trading_account_id,
            sanitize_csv_cell(ACCOUNT_NAME),
            ACCOUNT_CURRENCY,
            sanitize_csv_cell(ACCOUNT_TIMEZONE),
            sanitize_csv_cell(self.symbol),
            self.direction,
            self.status,
            format_utc_iso(self.opened_at_utc),
            format_utc_iso(self.closed_at_utc),
            fmt_dec(self.opened_volume, Q4),
            fmt_dec(self.closed_volume, Q4),
            fmt_dec(self.avg_entry_price, Q8),
            fmt_dec(self.avg_exit_price, Q8),
            fmt_dec(self.realized_gross_pnl, Q4),
            fmt_dec(self.commission_total, Q4),
            fmt_dec(self.swap_total, Q4),
            fmt_dec(self.fee_total, Q4),
            fmt_dec(self.realized_net_pnl, Q4),
            fmt_dec(self.initial_risk_amount, Q4) if self.initial_risk_amount is not None else "",
            fmt_dec(self.r_multiple, Q4) if self.r_multiple is not None else "",
            sanitize_csv_cell(self.strategy_tag) if self.strategy_tag else "",
            sanitize_csv_cell(self.emotion_tag) if self.emotion_tag else "",
            sanitize_csv_cell(self.mistake_tags) if self.mistake_tags else "",
            str(self.rating) if self.rating is not None else "",
            self.trading_session,
            str(self.opened_at_utc.hour),
            str(self.opened_at_utc.isoweekday()),
            str(self.holding_duration_sec),
            self.holding_bucket,
            self.outcome,
            fmt_dec(self.total_cost_abs, Q4),
            "true" if self.is_journal_tagged else "false",
        ]


@dataclass(frozen=True)
class DemoDataset:
    account_id: str
    anchor_midnight_utc: datetime
    trades: tuple[TradeRecord, ...]
    balance_deals: tuple[DealRecord, ...]
    all_deals: tuple[DealRecord, ...]
    final_balance: Decimal
    final_equity: Decimal


# ---------------------------------------------------------------------------
# Formatting, Classification & Decimal Math Helpers
# ---------------------------------------------------------------------------

def q4(value: Decimal) -> Decimal:
    return value.quantize(Q4, rounding=ROUND_HALF_UP)


def q8(value: Decimal) -> Decimal:
    return value.quantize(Q8, rounding=ROUND_HALF_UP)


def fmt_dec(value: Decimal, quantum: Decimal) -> str:
    return format(value.quantize(quantum, rounding=ROUND_HALF_UP), "f")


def format_utc_iso(dt: datetime) -> str:
    utc_dt = dt.astimezone(timezone.utc)
    return utc_dt.strftime("%Y-%m-%dT%H:%M:%SZ")


def utc_to_server_msc(dt_utc: datetime) -> int:
    """
    Convert a UTC datetime to MT5 server epoch milliseconds matching
    Mt5SyncService.parseAndValidateDeal:
      dealTimeUtc = dealTimeMsc - serverUtcOffsetSec * 1000
    """
    utc_ms = int(dt_utc.astimezone(timezone.utc).timestamp()) * 1000
    return utc_ms + SERVER_UTC_OFFSET_SEC * 1000


def classify_session(ts_utc: datetime) -> str:
    """Exact mirror of DataIntelligenceService.classifySession."""
    hour = ts_utc.astimezone(timezone.utc).hour
    if hour <= 6:
        return "ASIA"
    if hour <= 11:
        return "LONDON"
    if hour <= 15:
        return "LONDON_NY_OVERLAP"
    if hour <= 20:
        return "NEW_YORK"
    return "OFF_HOURS"


def classify_holding_bucket(opened_at_utc: datetime, closed_at_utc: datetime) -> str:
    """Exact mirror of DataIntelligenceService.classifyHoldingBucket."""
    sec = max(0, int((closed_at_utc - opened_at_utc).total_seconds()))
    if sec < 900:
        return "SCALP_LT_15M"
    if sec < 7200:
        return "INTRADAY_15M_2H"
    if sec < 86400:
        return "SESSION_2H_24H"
    return "SWING_GT_24H"


def sanitize_csv_cell(value: str | None) -> str:
    """Exact mirror of DataIntelligenceService.sanitizeCsvCell (CWE-1236)."""
    if not value:
        return ""
    formula_chars = ("=", "+", "-", "@", "\t", "\r")
    if value[0] in formula_chars or value.strip()[:1] in formula_chars:
        return "'" + value
    return value


def deterministic_uuid(rng: random.Random) -> str:
    return str(uuid.UUID(int=rng.getrandbits(128), version=4))


def rand_decimal(rng: random.Random, low: str, high: str, step: str) -> Decimal:
    lo = Decimal(low)
    hi = Decimal(high)
    st = Decimal(step)
    steps = int((hi - lo) / st)
    pick = rng.randint(0, max(0, steps))
    return lo + st * Decimal(pick)


def compute_sample_stats_decimal(values: list[Decimal]) -> tuple[Decimal, Decimal]:
    """Exact mirror of BehavioralAnomalyDetector.computeSampleStats."""
    n = len(values)
    mean = (sum(values, Decimal("0")) / Decimal(n)).quantize(Q8, rounding=ROUND_HALF_UP)
    sum_sq = sum(((v - mean) * (v - mean) for v in values), Decimal("0"))
    variance = (sum_sq / Decimal(n - 1)).quantize(Decimal("0.000000000001"), rounding=ROUND_HALF_UP)
    std_dev = variance.sqrt() if variance > Decimal("0") else Decimal("0")
    return mean, std_dev


def compute_gross_pnl_for_exit(
    spec: SymbolSpec,
    direction: str,
    volume: Decimal,
    entry_price: Decimal,
    exit_price: Decimal,
) -> Decimal:
    sign = Decimal("1") if direction == "LONG" else Decimal("-1")
    price_diff = (exit_price - entry_price) * sign
    if spec.is_jpy_quote:
        raw_pnl = (price_diff * volume * spec.contract_size) / exit_price
    else:
        raw_pnl = price_diff * volume * spec.contract_size
    return q4(raw_pnl)


def compute_exit_price_for_target_pnl(
    spec: SymbolSpec,
    direction: str,
    volume: Decimal,
    entry_price: Decimal,
    target_gross_pnl: Decimal,
) -> Decimal:
    sign = Decimal("1") if direction == "LONG" else Decimal("-1")
    if spec.is_jpy_quote:
        # Approx USDJPY price delta: pnl * entry / (vol * contract_size)
        raw_delta = (target_gross_pnl * entry_price) / (volume * spec.contract_size)
    else:
        raw_delta = target_gross_pnl / (volume * spec.contract_size)
    raw_exit = entry_price + raw_delta * sign
    if raw_exit <= spec.tick_size:
        raw_exit = spec.tick_size * Decimal("10")
    ticks = (raw_exit / spec.tick_size).quantize(Decimal("1"), rounding=ROUND_HALF_UP)
    snapped = ticks * spec.tick_size
    if snapped == entry_price:
        snapped = entry_price + (spec.tick_size * sign if target_gross_pnl >= 0 else -spec.tick_size * sign)
    return q8(snapped)


# ---------------------------------------------------------------------------
# Deterministic 84-Trade Dataset Generator
# ---------------------------------------------------------------------------

def select_31_active_weekdays(anchor_midnight_utc: datetime) -> list[date]:
    """
    Pick 31 deterministic weekday dates (Mon-Fri) across the 45-day calendar
    window [anchor_midnight_utc - 45 days, anchor_midnight_utc - 1 day].
    Any 45 consecutive calendar days contain 31 to 33 weekdays, so 31 active
    trading days are always available with endpoints preserved.
    """
    start_date = (anchor_midnight_utc - timedelta(days=45)).date()
    weekdays = [
        start_date + timedelta(days=offset)
        for offset in range(45)
        if (start_date + timedelta(days=offset)).weekday() < 5
    ]
    if len(weekdays) == 31:
        return weekdays

    # Preserve first and last weekday and prefer dropping interior Tue/Wed/Thu
    # so all Friday->Monday transitions remain intact for SWING_GT_24H trades.
    excess = len(weekdays) - 31
    mid_week_candidates = [
        i for i in range(2, len(weekdays) - 2) if weekdays[i].weekday() in (1, 2, 3)
    ]
    to_drop: set[int] = set()
    if excess > 0 and mid_week_candidates:
        step = max(1, len(mid_week_candidates) // (excess + 1))
        for k in range(excess):
            pos = min(len(mid_week_candidates) - 1, (k + 1) * step)
            to_drop.add(mid_week_candidates[pos])
    while len(to_drop) < excess:
        for i in range(1, len(weekdays) - 1):
            if i not in to_drop:
                to_drop.add(i)
                if len(to_drop) == excess:
                    break
    return [d for i, d in enumerate(weekdays) if i not in to_drop]


def build_session_time_slots_for_day(
    local_day: date,
    count: int,
    day_idx: int,
    is_overtrading_day: bool,
    swing_pair: tuple[date, date] | None,
    has_outgoing_swing: bool,
    rng: random.Random,
) -> list[tuple[str, int, int, bool, int]]:
    """
    Return chronological tuples of:
      (session, open_offset_min_from_local_midnight_utc, duration_min, is_revenge, revenge_gap_min)
    All closing timestamps stay strictly inside Bangkok local date `local_day`:
      (local_day - 1) 17:00 UTC (-420 min) <= close <= local_day 16:50 UTC (+1010 min).
    Non-revenge consecutive gaps are always >= 30 minutes.
    """
    can_use_early_ny = local_day.weekday() != 0  # Mon's L-1 is Sun; avoid Sun 18:00 UTC

    if is_overtrading_day and count == 7:
        # Overtrading Day #1 (day_idx == 14): 7 trades, includes Revenge #3 (idx 3, 4m) and Revenge #4 (idx 5, 10m)
        return [
            ("OFF_HOURS", -150, 28, False, 0),   # prev day 21:30 -> 21:58 UTC (LOSS)
            ("ASIA", 45, 35, False, 0),          # 00:45 -> 01:20 UTC (LOSS)
            ("ASIA", 145, 32, False, 0),         # 02:25 -> 02:57 UTC (LOSS -> precedes Revenge #3)
            ("ASIA", 181, 11, True, 4),          # 03:01 -> 03:12 UTC (Revenge #3 + Lot-Spike #2, SCALP, LOSS)
            ("ASIA", 240, 26, False, 0),         # 04:00 -> 04:26 UTC (LOSS -> precedes Revenge #4)
            ("ASIA", 276, 12, True, 10),         # 04:36 -> 04:48 UTC (Revenge #4, SCALP, LOSS)
            ("LONDON", 495, 58, False, 0),       # 08:15 -> 09:13 UTC (WIN recovery)
        ]

    if is_overtrading_day and count == 8:
        # Overtrading Day #2 (day_idx == 25): 8 trades, includes Revenge #6 (idx 4, 6m)
        return [
            ("OFF_HOURS", -140, 22, False, 0),   # prev day 21:40 -> 22:02 UTC (LOSS)
            ("ASIA", 35, 30, False, 0),          # 00:35 -> 01:05 UTC (LOSS)
            ("ASIA", 120, 42, False, 0),         # 02:00 -> 02:42 UTC (WIN)
            ("ASIA", 210, 24, False, 0),         # 03:30 -> 03:54 UTC (LOSS -> precedes Revenge #6)
            ("ASIA", 240, 9, True, 6),           # 04:00 -> 04:09 UTC (Revenge #6 + Lot-Spike #4, SCALP, LOSS)
            ("LONDON", 455, 52, False, 0),       # 07:35 -> 08:27 UTC (LOSS)
            ("LONDON_NY_OVERLAP", 740, 48, False, 0),  # 12:20 -> 13:08 UTC (WIN)
            ("NEW_YORK", 965, 25, False, 0),     # 16:05 -> 16:30 UTC (LOSS)
        ]

    # Single-trade quiet days
    if count == 1:
        if day_idx == 0:
            # First day of window: open in LONDON so initial deposit at 00:05 UTC precedes it
            return [("LONDON", 480, 145, False, 0)]
        return [("LONDON_NY_OVERLAP", 755, 160, False, 0)]

    # Special normal days carrying standalone revenge trades
    if day_idx == 4:
        # 3 trades: ASIA loss -> Revenge #1 (+7m) -> LONDON_NY_OVERLAP win
        return [
            ("ASIA", 90, 34, False, 0),          # 01:30 -> 02:04 UTC (LOSS)
            ("ASIA", 131, 10, True, 7),          # 02:11 -> 02:21 UTC (Revenge #1, SCALP, LOSS)
            ("LONDON_NY_OVERLAP", 750, 85, False, 0),
        ]

    if day_idx == 12:
        # 3 trades: LONDON win -> LONDON_NY_OVERLAP loss -> Revenge #2 (+5m)
        return [
            ("LONDON", 470, 72, False, 0),
            ("LONDON_NY_OVERLAP", 745, 38, False, 0),  # 12:25 -> 13:03 UTC (LOSS)
            ("LONDON_NY_OVERLAP", 788, 12, True, 5),   # 13:08 -> 13:20 UTC (Revenge #2, SCALP, LOSS)
        ]

    if day_idx == 22:
        # 3 trades: ASIA loss -> Revenge #5 (+12m, small win) -> LONDON win
        return [
            ("ASIA", 75, 28, False, 0),          # 01:15 -> 01:43 UTC (LOSS)
            ("ASIA", 115, 13, True, 12),         # 01:55 -> 02:08 UTC (Revenge #5, SCALP, small WIN)
            ("LONDON", 510, 150, False, 0),
        ]

    # Special day for Lot-Spike #1 in OFF_HOURS
    if day_idx == 8:
        return [
            ("OFF_HOURS", -135, 36, False, 0),   # prev day 21:45 -> 22:21 UTC (Lot-Spike #1, LOSS)
            ("LONDON", 465, 95, False, 0),
            ("LONDON_NY_OVERLAP", 770, 68, False, 0),
        ]

    # Special day for Lot-Spike #3 in LONDON
    if day_idx == 18:
        return [
            ("LONDON", 485, 64, False, 0),       # Lot-Spike #3 (WIN)
            ("LONDON_NY_OVERLAP", 760, 140, False, 0),
        ]

    # Days with an incoming Friday->Monday SWING_GT_24H trade closing at 08:30 UTC
    if swing_pair is not None:
        if count == 2:
            return [
                ("LONDON_NY_OVERLAP", 510, 0, False, 0),  # placeholder overridden by swing open/close
                ("LONDON_NY_OVERLAP", 760, 88, False, 0),
            ]
        return [
            ("LONDON_NY_OVERLAP", 510, 0, False, 0),      # placeholder overridden by swing open/close
            ("LONDON", 600, 55, False, 0),                # 10:00 -> 10:55 UTC
            ("NEW_YORK", 965, 28, False, 0),              # 16:05 -> 16:33 UTC
        ]

    # Days with an outgoing Friday swing trade opening at 14:15 UTC: keep all regular trades closed by 13:15 UTC
    if has_outgoing_swing:
        if count == 2:
            return [
                ("ASIA", 120 + rng.randint(0, 40), rng.randint(25, 55), False, 0),
                ("LONDON", 460 + rng.randint(0, 45), rng.randint(60, 145), False, 0),
            ]
        return [
            ("OFF_HOURS", -145 + rng.randint(0, 30), rng.randint(20, 45), False, 0),
            ("LONDON", 445 + rng.randint(0, 25), rng.randint(45, 75), False, 0),
            ("LONDON", 590 + rng.randint(0, 20), rng.randint(65, 110), False, 0),
        ]

    # Regular 2-trade and 3-trade day templates for rich session, hour & holding-bucket diversity
    templates_2: list[list[tuple[str, int, int]]] = [
        [("LONDON", 455, 78), ("LONDON_NY_OVERLAP", 760, 155)],
        [("OFF_HOURS", -145, 32), ("LONDON", 495, 145)],
        [("LONDON", 440, 150), ("NEW_YORK", 965, 30)],
        [("ASIA", 110, 42), ("LONDON_NY_OVERLAP", 745, 86)],
        [("LONDON", 520, 11), ("LONDON_NY_OVERLAP", 790, 138)],
        [("NEW_YORK" if can_use_early_ny else "OFF_HOURS", -340 if can_use_early_ny else -120, 46), ("LONDON", 475, 132)],
        [("LONDON", 465, 62), ("LONDON_NY_OVERLAP", 735, 165)],
    ]
    templates_3: list[list[tuple[str, int, int]]] = [
        [("ASIA", 95, 34), ("LONDON", 460, 72), ("LONDON_NY_OVERLAP", 765, 140)],
        [("NEW_YORK" if can_use_early_ny else "ASIA", -320 if can_use_early_ny else 130, 52), ("LONDON", 475, 130), ("LONDON_NY_OVERLAP", 785, 64)],
        [("OFF_HOURS", -130, 26), ("LONDON", 485, 135), ("NEW_YORK", 965, 28)],
        [("LONDON", 440, 12), ("LONDON", 555, 76), ("LONDON_NY_OVERLAP", 755, 150)],
        [("NEW_YORK" if can_use_early_ny else "OFF_HOURS", -355 if can_use_early_ny else -140, 44), ("LONDON", 465, 58), ("NEW_YORK", 970, 26)],
        [("ASIA", 140, 14), ("LONDON", 470, 142), ("LONDON_NY_OVERLAP", 770, 54)],
    ]

    if count == 2:
        chosen = templates_2[day_idx % len(templates_2)]
    else:
        chosen = templates_3[day_idx % len(templates_3)]

    result: list[tuple[str, int, int, bool, int]] = []
    for sess, base_start, base_dur in chosen:
        jitter = rng.randint(-8, 8)
        start = base_start + jitter
        dur = max(6, base_dur + rng.randint(-4, 4))
        # Clamp strictly within session hour & Bangkok local day bounds
        if sess == "OFF_HOURS":
            start = max(-175, min(-70, start))
            dur = min(dur, (-10) - start)
        elif sess == "NEW_YORK" and base_start < 0:
            start = max(-405, min(-240, start))
            dur = min(dur, (-190) - start)
        elif sess == "NEW_YORK" and base_start > 0:
            start = max(960, min(978, start))
            dur = min(dur, 1008 - start)
        elif sess == "ASIA":
            start = max(25, min(360, start))
            dur = min(dur, 405 - start)
        elif sess == "LONDON":
            start = max(425, min(685, start))
            if base_dur >= 120:
                dur = max(125, dur)
            dur = min(dur, 710 - start)
        elif sess == "LONDON_NY_OVERLAP":
            start = max(725, min(895, start))
            if base_dur >= 120:
                dur = max(125, dur)
            dur = min(dur, 945 - start)

        # Ensure strictly >= 30 min after prior trade on same day
        if result:
            prev_end = result[-1][1] + result[-1][2]
            if start < prev_end + 30:
                start = prev_end + 32
        result.append((sess, start, dur, False, 0))
    return result


def generate_dataset(anchor_midnight_utc: datetime) -> DemoDataset:
    rng = random.Random(SEED)
    account_id = deterministic_uuid(rng)

    active_days = select_31_active_weekdays(anchor_midnight_utc)
    assert len(active_days) == 31

    # Daily trade counts across 31 active Bangkok local trading days:
    # 2 days with 1 trade + 14 days with 2 trades + 13 days with 3 trades
    # + 2 overtrading days (7 and 8 trades) = 84 closed trades (median = 2.00).
    overtrading_days = {14: 7, 25: 8}
    one_trade_days = {0, 13}
    three_trade_days = {2, 4, 6, 8, 10, 12, 16, 17, 20, 22, 24, 27, 29}
    daily_counts: list[int] = []
    for idx in range(31):
        if idx in overtrading_days:
            daily_counts.append(overtrading_days[idx])
        elif idx in one_trade_days:
            daily_counts.append(1)
        elif idx in three_trade_days:
            daily_counts.append(3)
        else:
            daily_counts.append(2)
    assert sum(daily_counts) == 84

    # Find up to 3 unreserved multi-day transitions (preferring Friday->Monday)
    # for non-overlapping SWING_GT_24H trades; never chain back-to-back swing days.
    reserved_days = {0, 4, 8, 12, 13, 14, 18, 22, 25}
    swing_mon_indices: dict[int, tuple[date, date]] = {}
    outgoing_fri_indices: set[int] = set()
    for prefer_weekend in (True, False):
        for idx in range(1, 31):
            if len(swing_mon_indices) >= 3:
                break
            if (
                idx in reserved_days
                or (idx - 1) in reserved_days
                or idx in swing_mon_indices
                or (idx - 1) in swing_mon_indices
                or idx in outgoing_fri_indices
                or (idx - 1) in outgoing_fri_indices
            ):
                continue
            prev_d = active_days[idx - 1]
            curr_d = active_days[idx]
            if prefer_weekend:
                matches = prev_d.weekday() == 4 and curr_d.weekday() == 0 and (curr_d - prev_d).days == 3
            else:
                matches = (curr_d - prev_d).days >= 2
            if matches:
                swing_mon_indices[idx] = (prev_d, curr_d)
                outgoing_fri_indices.add(idx - 1)

    # Balanced symbol rotation pool (total = 84): XAUUSD(20), EURUSD(18), GBPUSD(16), USDJPY(15), US100(15)
    symbol_quota = (
        ["XAUUSD"] * 20
        + ["EURUSD"] * 18
        + ["GBPUSD"] * 16
        + ["USDJPY"] * 15
        + ["US100"] * 15
    )
    rng.shuffle(symbol_quota)

    # First pass: generate raw chronological schedule of 84 slots
    raw_slots: list[dict[str, object]] = []
    for day_idx, local_day in enumerate(active_days):
        count = daily_counts[day_idx]
        day_entries = build_session_time_slots_for_day(
            local_day=local_day,
            count=count,
            day_idx=day_idx,
            is_overtrading_day=(day_idx in overtrading_days),
            swing_pair=swing_mon_indices.get(day_idx),
            has_outgoing_swing=(day_idx in outgoing_fri_indices),
            rng=rng,
        )
        local_midnight_utc = datetime.combine(local_day, time(0, 0), tzinfo=timezone.utc)
        for slot_in_day, (sess, start_off_min, dur_min, is_rev, rev_gap) in enumerate(day_entries):
            is_swing = (day_idx in swing_mon_indices and slot_in_day == 0)
            if is_swing:
                fri_date, mon_date = swing_mon_indices[day_idx]
                opened_utc = datetime.combine(fri_date, time(14, 15), tzinfo=timezone.utc)
                closed_utc = datetime.combine(mon_date, time(8, 30), tzinfo=timezone.utc)
                sess = classify_session(opened_utc)  # LONDON_NY_OVERLAP
            else:
                opened_utc = local_midnight_utc + timedelta(minutes=start_off_min)
                closed_utc = opened_utc + timedelta(minutes=dur_min)
            raw_slots.append(
                {
                    "day_idx": day_idx,
                    "slot_in_day": slot_in_day,
                    "local_day": local_day,
                    "session": sess,
                    "opened_utc": opened_utc,
                    "closed_utc": closed_utc,
                    "is_revenge": is_rev,
                    "revenge_gap_min": rev_gap,
                    "is_swing": is_swing,
                    "is_overtrading_day": day_idx in overtrading_days,
                }
            )

    assert len(raw_slots) == 84

    # Pin exact indices for the 4 Lot-Size Spikes (each on a distinct symbol)
    lot_spike_targets: dict[int, tuple[str, Decimal, bool]] = {}
    for idx, slot in enumerate(raw_slots):
        if slot["day_idx"] == 8 and slot["slot_in_day"] == 0:
            lot_spike_targets[idx] = ("XAUUSD", Decimal("1.4000"), False)
        elif slot["day_idx"] == 14 and slot["slot_in_day"] == 3:
            lot_spike_targets[idx] = ("EURUSD", Decimal("1.5000"), False)
        elif slot["day_idx"] == 18 and slot["slot_in_day"] == 0:
            lot_spike_targets[idx] = ("GBPUSD", Decimal("1.2500"), True)
        elif slot["day_idx"] == 25 and slot["slot_in_day"] == 4:
            lot_spike_targets[idx] = ("US100", Decimal("1.3000"), False)
    assert len(lot_spike_targets) == 4

    # Assign symbols respecting exact quotas and pinned lot-spike symbols
    remaining_symbols = list(symbol_quota)
    assigned_symbols: list[str | None] = [None] * 84
    for idx, (sym, _, _) in lot_spike_targets.items():
        assigned_symbols[idx] = sym
        remaining_symbols.remove(sym)
    for idx in range(84):
        if assigned_symbols[idx] is None:
            assigned_symbols[idx] = remaining_symbols.pop()
    assert not remaining_symbols

    # Identify exact predecessor indices of the 6 revenge trades (MUST be losses)
    revenge_indices = {idx for idx, s in enumerate(raw_slots) if s["is_revenge"]}
    assert len(revenge_indices) == 6
    revenge_predecessors = {idx - 1 for idx in revenge_indices}

    # Pick 8 winning LONDON / LONDON_NY_OVERLAP trades (non-revenge, non-lot-spike, duration >= 45m)
    # to be 3-deal partial-close positions
    partial_close_indices: set[int] = set()
    for idx, slot in enumerate(raw_slots):
        if len(partial_close_indices) >= 8:
            break
        if (
            idx not in revenge_indices
            and idx not in revenge_predecessors
            and idx not in lot_spike_targets
            and slot["session"] in ("LONDON", "LONDON_NY_OVERLAP")
            and not slot["is_overtrading_day"]
            and int((slot["closed_utc"] - slot["opened_utc"]).total_seconds()) >= 2700
        ):
            partial_close_indices.add(idx)
    assert len(partial_close_indices) >= 6

    # Pick exactly 13 trades (~15.48%) to remain intentionally untagged -> 71/84 = 84.52% tagged
    # Exclude revenge trades, lot-spike trades, and partial-close showcase trades from untagged set
    untagged_candidates = [
        idx
        for idx in range(84)
        if idx not in revenge_indices
        and idx not in lot_spike_targets
        and idx not in partial_close_indices
        and not raw_slots[idx]["is_swing"]
    ]
    rng.shuffle(untagged_candidates)
    untagged_indices = set(untagged_candidates[:13])
    assert len(untagged_indices) == 13

    # Build deals and trades
    next_deal_ticket = 9100000001
    next_order_ticket = 8100000001
    next_position_id = 7100000001

    # Reserve ticket #1 for initial deposit (placed 6h before earliest trade open)
    first_open_utc = min(slot["opened_utc"] for slot in raw_slots)
    initial_deposit_utc = first_open_utc - timedelta(hours=6)
    mid_deposit_utc = raw_slots[41]["closed_utc"] + timedelta(minutes=12)
    withdrawal_utc = raw_slots[63]["closed_utc"] + timedelta(minutes=12)

    balance_deals: list[DealRecord] = []

    def make_balance_deal(amount: Decimal, dt_utc: datetime, comment: str) -> DealRecord:
        nonlocal next_deal_ticket
        ticket = str(next_deal_ticket)
        next_deal_ticket += 1
        return DealRecord(
            external_deal_ticket=ticket,
            external_order_ticket=None,
            external_position_id=None,
            symbol=None,
            deal_type="BALANCE",
            entry_type="NONE",
            volume=ZERO4,
            price=ZERO8,
            profit=q4(amount),
            commission=ZERO4,
            swap=ZERO4,
            fee=ZERO4,
            magic_number="0",
            reason="OTHER",
            comment=comment,
            deal_time_utc=dt_utc,
            deal_time_msc=utc_to_server_msc(dt_utc),
        )

    balance_deals.append(make_balance_deal(INITIAL_BALANCE, initial_deposit_utc, "Initial Demo Deposit"))

    # Outcome & strategy assignment per trade
    revenge_list_sorted = sorted(revenge_indices)
    # 5 out of 6 revenge trades lose; only the 5th (index 4 in sorted list) is a small win
    revenge_winner_idx = revenge_list_sorted[4]

    session_win_counters: dict[str, int] = {s: 0 for s in SESSION_ORDER}
    trades: list[TradeRecord] = []

    for idx, slot in enumerate(raw_slots):
        symbol = str(assigned_symbols[idx])
        spec = SYMBOL_SPECS[symbol]
        session = str(slot["session"])
        opened_utc: datetime = slot["opened_utc"]  # type: ignore[assignment]
        closed_utc: datetime = slot["closed_utc"]  # type: ignore[assignment]
        is_revenge = bool(slot["is_revenge"])
        is_lot_spike = idx in lot_spike_targets
        is_partial = idx in partial_close_indices
        is_swing = bool(slot["is_swing"])
        is_overtrading = bool(slot["is_overtrading_day"])

        # Determine win/loss deterministically to guarantee clean session & anomaly patterns
        if idx in revenge_predecessors:
            is_win = False
        elif is_revenge:
            is_win = (idx == revenge_winner_idx)
        elif is_lot_spike:
            is_win = lot_spike_targets[idx][2]
        elif is_partial or is_swing:
            is_win = True
        else:
            count_in_sess = session_win_counters[session]
            session_win_counters[session] = count_in_sess + 1
            if session == "LONDON":
                is_win = (count_in_sess % 4) != 3  # ~75% win rate
            elif session == "LONDON_NY_OVERLAP":
                is_win = (count_in_sess % 3) != 2  # ~67% win rate
            elif session == "NEW_YORK":
                is_win = (count_in_sess % 2) == 0  # ~50% win rate
            elif session == "ASIA":
                is_win = (count_in_sess % 4) == 0  # ~25% win rate
            else:  # OFF_HOURS
                is_win = (count_in_sess % 5) == 0  # ~20% win rate

        direction = "LONG" if rng.random() < 0.54 else "SHORT"
        entry_deal_type = "BUY" if direction == "LONG" else "SELL"
        exit_deal_type = "SELL" if direction == "LONG" else "BUY"

        # Volume
        if is_lot_spike:
            volume = lot_spike_targets[idx][1]
        elif is_partial:
            volume = rng.choice([Decimal("0.1500"), Decimal("0.1800"), Decimal("0.2000")])
        else:
            volume = rng.choice(BASELINE_LOTS)

        # Realistic entry price anchored near symbol base with smooth drift
        drift_frac = Decimal(str(idx - 42)) / Decimal("42")
        noise_frac = Decimal(str(rng.randint(-45, 45))) / Decimal("100")
        raw_entry = spec.base_price + (spec.price_range * (drift_frac * Decimal("0.4") + noise_frac * Decimal("0.6")))
        entry_ticks = (raw_entry / spec.tick_size).quantize(Decimal("1"), rounding=ROUND_HALF_UP)
        entry_price = q8(entry_ticks * spec.tick_size)

        # Target gross PnL calibrated for realistic $10k account dynamics & Monte Carlo distribution
        if is_lot_spike:
            if is_win:
                target_gross = rand_decimal(rng, "240.00", "310.00", "5.00")
            else:
                target_gross = -rand_decimal(rng, "390.00", "520.00", "5.00")
        elif is_revenge:
            if is_win:
                target_gross = rand_decimal(rng, "45.00", "75.00", "2.50")
            else:
                target_gross = -rand_decimal(rng, "145.00", "235.00", "5.00")
        elif is_swing:
            target_gross = rand_decimal(rng, "245.00", "340.00", "5.00")
        elif is_partial:
            target_gross = rand_decimal(rng, "215.00", "325.00", "5.00")
        elif session in ("LONDON", "LONDON_NY_OVERLAP"):
            if is_win:
                target_gross = rand_decimal(rng, "145.00", "265.00", "5.00")
            else:
                target_gross = -rand_decimal(rng, "75.00", "125.00", "2.50")
        elif session == "NEW_YORK":
            if is_win:
                target_gross = rand_decimal(rng, "115.00", "185.00", "5.00")
            else:
                target_gross = -rand_decimal(rng, "85.00", "135.00", "2.50")
        else:  # ASIA / OFF_HOURS chop
            if is_win:
                target_gross = rand_decimal(rng, "65.00", "115.00", "2.50")
            else:
                target_gross = -rand_decimal(rng, "105.00", "175.00", "5.00")

        # Costs: commission per side, swap on longer/overnight holds, small ECN fee on XAUUSD/US100
        entry_comm = q4(-(spec.commission_per_lot_side * volume))
        entry_fee = q4(-(spec.fee_per_lot_round_turn * volume * Decimal("0.5")))
        hold_sec = int((closed_utc - opened_utc).total_seconds())
        if is_swing:
            total_swap = q4(-(Decimal("3.80") * volume))
        elif hold_sec >= 7200 and opened_utc.hour >= 20:
            total_swap = q4(-(Decimal("1.40") * volume))
        elif hold_sec >= 7200 and (idx % 3 == 0):
            total_swap = q4(-(Decimal("0.85") * volume))
        else:
            total_swap = ZERO4

        position_id = str(next_position_id)
        next_position_id += 1

        # Entry deal (IN)
        in_deal_ticket = str(next_deal_ticket)
        next_deal_ticket += 1
        in_order_ticket = str(next_order_ticket)
        next_order_ticket += 1

        entry_comment = (
            "Revenge re-entry" if is_revenge
            else "Oversized momentum entry" if is_lot_spike
            else f"{session.lower().replace('_', ' ')} entry"
        )
        in_deal = DealRecord(
            external_deal_ticket=in_deal_ticket,
            external_order_ticket=in_order_ticket,
            external_position_id=position_id,
            symbol=symbol,
            deal_type=entry_deal_type,
            entry_type="IN",
            volume=q4(volume),
            price=entry_price,
            profit=ZERO4,
            commission=entry_comm,
            swap=ZERO4,
            fee=entry_fee,
            magic_number="0",
            reason="CLIENT",
            comment=entry_comment,
            deal_time_utc=opened_utc,
            deal_time_msc=utc_to_server_msc(opened_utc),
        )

        trade_deals: list[DealRecord] = [in_deal]

        if is_partial:
            # Split into 2 OUT deals (40% partial TP + 60% runner exit)
            vol_1 = q4(volume * Decimal("0.40"))
            vol_2 = q4(volume - vol_1)
            mid_exit_utc = opened_utc + timedelta(seconds=int(hold_sec * 0.55))
            # Snap mid_exit_utc to whole seconds
            mid_exit_utc = mid_exit_utc.replace(microsecond=0)

            target_1 = q4(target_gross * Decimal("0.32"))
            target_2 = q4(target_gross - target_1)
            exit_price_1 = compute_exit_price_for_target_pnl(spec, direction, vol_1, entry_price, target_1)
            exit_price_2 = compute_exit_price_for_target_pnl(spec, direction, vol_2, entry_price, target_2)
            gross_1 = compute_gross_pnl_for_exit(spec, direction, vol_1, entry_price, exit_price_1)
            gross_2 = compute_gross_pnl_for_exit(spec, direction, vol_2, entry_price, exit_price_2)

            comm_1 = q4(-(spec.commission_per_lot_side * vol_1))
            comm_2 = q4(-(spec.commission_per_lot_side * vol_2))
            fee_1 = q4(-(spec.fee_per_lot_round_turn * vol_1 * Decimal("0.5")))
            fee_2 = q4(-(spec.fee_per_lot_round_turn * vol_2 * Decimal("0.5")))
            swap_1 = q4(total_swap * Decimal("0.40"))
            swap_2 = q4(total_swap - swap_1)

            out1_ticket = str(next_deal_ticket)
            next_deal_ticket += 1
            out1_order = str(next_order_ticket)
            next_order_ticket += 1
            trade_deals.append(
                DealRecord(
                    external_deal_ticket=out1_ticket,
                    external_order_ticket=out1_order,
                    external_position_id=position_id,
                    symbol=symbol,
                    deal_type=exit_deal_type,
                    entry_type="OUT",
                    volume=vol_1,
                    price=exit_price_1,
                    profit=gross_1,
                    commission=comm_1,
                    swap=swap_1,
                    fee=fee_1,
                    magic_number="0",
                    reason="CLIENT",
                    comment="Partial TP scale-out 40%",
                    deal_time_utc=mid_exit_utc,
                    deal_time_msc=utc_to_server_msc(mid_exit_utc),
                )
            )

            out2_ticket = str(next_deal_ticket)
            next_deal_ticket += 1
            out2_order = str(next_order_ticket)
            next_order_ticket += 1
            trade_deals.append(
                DealRecord(
                    external_deal_ticket=out2_ticket,
                    external_order_ticket=out2_order,
                    external_position_id=position_id,
                    symbol=symbol,
                    deal_type=exit_deal_type,
                    entry_type="OUT",
                    volume=vol_2,
                    price=exit_price_2,
                    profit=gross_2,
                    commission=comm_2,
                    swap=swap_2,
                    fee=fee_2,
                    magic_number="0",
                    reason="TP",
                    comment="Final runner exit 60%",
                    deal_time_utc=closed_utc,
                    deal_time_msc=utc_to_server_msc(closed_utc),
                )
            )
            avg_exit_price = q8((exit_price_1 * vol_1 + exit_price_2 * vol_2) / volume)
        else:
            exit_price = compute_exit_price_for_target_pnl(spec, direction, volume, entry_price, target_gross)
            gross_pnl = compute_gross_pnl_for_exit(spec, direction, volume, entry_price, exit_price)
            exit_comm = q4(-(spec.commission_per_lot_side * volume))
            exit_fee = q4(-(spec.fee_per_lot_round_turn * volume * Decimal("0.5")))

            out_ticket = str(next_deal_ticket)
            next_deal_ticket += 1
            out_order = str(next_order_ticket)
            next_order_ticket += 1
            exit_reason = "TP" if gross_pnl > Decimal("0") else "SL"
            exit_comment = (
                "Stopped on revenge tilt" if (is_revenge and not is_win)
                else "Oversized stop hit" if (is_lot_spike and not is_win)
                else "TP target reached" if gross_pnl > Decimal("0")
                else "Stop loss hit"
            )
            trade_deals.append(
                DealRecord(
                    external_deal_ticket=out_ticket,
                    external_order_ticket=out_order,
                    external_position_id=position_id,
                    symbol=symbol,
                    deal_type=exit_deal_type,
                    entry_type="OUT",
                    volume=q4(volume),
                    price=exit_price,
                    profit=gross_pnl,
                    commission=exit_comm,
                    swap=total_swap,
                    fee=exit_fee,
                    magic_number="0",
                    reason=exit_reason,
                    comment=exit_comment,
                    deal_time_utc=closed_utc,
                    deal_time_msc=utc_to_server_msc(closed_utc),
                )
            )
            avg_exit_price = exit_price

        # Exact Bronze-to-Silver aggregation mirroring TradeNormalizationService.summarizeLeg
        realized_gross = q4(sum((d.profit for d in trade_deals), ZERO4))
        commission_total = q4(sum((d.commission for d in trade_deals), ZERO4))
        swap_total = q4(sum((d.swap for d in trade_deals), ZERO4))
        fee_total = q4(sum((d.fee for d in trade_deals), ZERO4))
        realized_net = q4(realized_gross + commission_total + swap_total + fee_total)

        # Journal metadata (~85% tagged: 71 tagged, 13 untagged)
        if idx in untagged_indices:
            strategy_tag = None
            emotion_tag = None
            mistake_tags = None
            journal_notes = None
            rating = None
            initial_risk = None
            r_multiple = None
        else:
            strategy_tag, emotion_tag, mistake_tags, rating, journal_notes = assign_journal_metadata(
                session=session,
                is_win=(realized_net > Decimal("0")),
                is_revenge=is_revenge,
                is_lot_spike=is_lot_spike,
                is_overtrading=is_overtrading,
                is_partial=is_partial,
                is_swing=is_swing,
                rng=rng,
            )
            if is_lot_spike:
                initial_risk = rand_decimal(rng, "260.0000", "340.0000", "10.0000")
            elif is_revenge:
                initial_risk = rand_decimal(rng, "110.0000", "150.0000", "10.0000")
            else:
                initial_risk = rand_decimal(rng, "85.0000", "130.0000", "5.0000")
            initial_risk = q4(initial_risk)
            r_multiple = q4(realized_net / initial_risk)

        trades.append(
            TradeRecord(
                trade_id=deterministic_uuid(rng),
                trading_account_id=account_id,
                mt5_position_id=position_id,
                symbol=symbol,
                direction=direction,
                status="CLOSED",
                opened_at_utc=opened_utc,
                closed_at_utc=closed_utc,
                opened_volume=q4(volume),
                closed_volume=q4(volume),
                avg_entry_price=entry_price,
                avg_exit_price=avg_exit_price,
                realized_gross_pnl=realized_gross,
                commission_total=commission_total,
                swap_total=swap_total,
                fee_total=fee_total,
                realized_net_pnl=realized_net,
                initial_risk_amount=initial_risk,
                r_multiple=r_multiple,
                strategy_tag=strategy_tag,
                emotion_tag=emotion_tag,
                mistake_tags=mistake_tags,
                journal_notes=journal_notes,
                rating=rating,
                is_partial_close=is_partial,
                is_revenge_intended=is_revenge,
                is_lot_spike_intended=is_lot_spike,
                deals=tuple(trade_deals),
            )
        )

    balance_deals.append(make_balance_deal(MID_DEPOSIT_AMOUNT, mid_deposit_utc, "Mid-Period Capital Top-Up"))
    balance_deals.append(make_balance_deal(WITHDRAWAL_AMOUNT, withdrawal_utc, "Scheduled Profit Withdrawal"))

    # Sort trades identically to DataIntelligenceService.queryGoldTradeFact
    trades.sort(key=lambda t: (t.closed_at_utc, t.trade_id))

    all_deals: list[DealRecord] = list(balance_deals)
    for t in trades:
        all_deals.extend(t.deals)
    all_deals.sort(key=lambda d: (d.deal_time_msc, int(d.external_deal_ticket)))

    total_net_pnl = q4(sum((t.realized_net_pnl for t in trades), ZERO4))
    total_cashflow = q4(sum((d.profit for d in balance_deals), ZERO4))
    final_balance = q4(total_cashflow + total_net_pnl)

    dataset = DemoDataset(
        account_id=account_id,
        anchor_midnight_utc=anchor_midnight_utc,
        trades=tuple(trades),
        balance_deals=tuple(balance_deals),
        all_deals=tuple(all_deals),
        final_balance=final_balance,
        final_equity=final_balance,
    )
    validate_dataset(dataset)
    return dataset


def assign_journal_metadata(
    session: str,
    is_win: bool,
    is_revenge: bool,
    is_lot_spike: bool,
    is_overtrading: bool,
    is_partial: bool,
    is_swing: bool,
    rng: random.Random,
) -> tuple[str, str, str | None, int, str]:
    if is_revenge and is_lot_spike:
        return (
            "FOMO Chase",
            "Tilted",
            "revenge-entry,oversized-lot",
            1,
            "Doubled down immediately after stop-out with oversized lot; broke daily risk rules.",
        )
    if is_revenge:
        if is_win:
            return (
                "FOMO Chase",
                "Impatient",
                "revenge-entry,early-exit",
                2,
                "Re-entered within minutes after a loss; scratched green but violated cooldown protocol.",
            )
        return (
            "FOMO Chase",
            "Anxious",
            "revenge-entry,chased-chop",
            1,
            "Impulsive re-entry right after prior stop-out during low-quality chop.",
        )
    if is_lot_spike:
        if is_win:
            return (
                "London Breakout",
                "Impatient",
                "oversized-lot",
                2,
                "Setup aligned with London breakout, but lot size exceeded risk sizing guidelines.",
            )
        return (
            "FOMO Chase",
            "Anxious",
            "oversized-lot,ignored-session-rule",
            1,
            "Oversized position taken outside core session; drawdown impact amplified.",
        )

    if session in ("LONDON", "LONDON_NY_OVERLAP"):
        strategy = rng.choice(["London Breakout", "Liquidity Sweep", "VWAP Pullback"])
        if is_win:
            emotion = rng.choice(["Calm", "Focused"])
            rating = 5 if (is_partial or is_swing) else rng.choice([4, 5])
            note = (
                "Clean scale-out at 1.2R and runner to full liquidity target."
                if is_partial
                else "Multi-session swing held cleanly across structural breakout."
                if is_swing
                else "Executed A+ playbook setup during peak session liquidity."
            )
            return strategy, emotion, None, rating, note
        emotion = rng.choice(["Calm", "Focused"])
        mistake = "early-entry" if rng.random() < 0.45 else None
        return strategy, emotion, mistake, 3, "Valid planned setup stopped cleanly at predefined invalidation."

    if session == "NEW_YORK":
        strategy = rng.choice(["VWAP Pullback", "Liquidity Sweep", "Mean Reversion"])
        if is_win:
            return strategy, rng.choice(["Focused", "Calm"]), None, 4, "Captured NY continuation off intraday VWAP."
        return (
            strategy,
            rng.choice(["Impatient", "Anxious"]),
            "late-session-chase",
            2,
            "Entered late in NY move as momentum faded.",
        )

    # ASIA / OFF_HOURS chop
    strategy = "FOMO Chase" if (not is_win or rng.random() < 0.70) else "Mean Reversion"
    emotion = "Anxious" if (not is_win or rng.random() < 0.75) else "Impatient"
    if is_win:
        return (
            strategy,
            emotion,
            "ignored-session-rule" if is_overtrading else None,
            3,
            "Low-liquidity range scalp worked, though outside primary London/Overlap edge.",
        )
    mistake = "overtrading,chased-chop" if is_overtrading else "fomo-chase,ignored-session-rule"
    return (
        strategy,
        emotion,
        mistake,
        1 if is_overtrading else 2,
        "Traded thin session chop outside core playbook; leaked edge on noise.",
    )


# ---------------------------------------------------------------------------
# Built-In Dataset Self-Verification (Mirrors Backend Java Invariants)
# ---------------------------------------------------------------------------

def validate_dataset(dataset: DemoDataset) -> None:
    trades = dataset.trades
    assert len(trades) == 84, f"Expected 84 closed trades, got {len(trades)}"
    assert len(dataset.balance_deals) == 3, "Expected 3 balance deals"

    # 1. Exact Bronze-to-Silver PnL reconciliation & deal lineage
    trading_deals = [d for d in dataset.all_deals if d.deal_type in ("BUY", "SELL")]
    assert len(trading_deals) > 2 * len(trades), "Expected partial-close allocations > 2x trades"
    bronze_net = q4(sum((d.profit + d.commission + d.swap + d.fee for d in trading_deals), ZERO4))
    silver_net = q4(sum((t.realized_net_pnl for t in trades), ZERO4))
    assert bronze_net == silver_net, f"Reconciliation mismatch: bronze={bronze_net}, silver={silver_net}"

    # Verify initial deposit precedes earliest trading deal (AccountBaselineResolver)
    earliest_trading_utc = min(d.deal_time_utc for d in trading_deals)
    assert dataset.balance_deals[0].deal_time_utc <= earliest_trading_utc

    # 2. Strictly non-overlapping chronological trade order
    for i in range(1, len(trades)):
        assert trades[i].opened_at_utc > trades[i - 1].closed_at_utc, (
            f"Trade {i} overlaps trade {i - 1}: "
            f"{trades[i - 1].closed_at_utc} vs {trades[i].opened_at_utc}"
        )

    # 3. Verify Revenge Trading count == 6 (window <= 15m after losing trade)
    revenge_count = 0
    revenge_losses = 0
    revenge_pnl = ZERO4
    for i in range(1, len(trades)):
        prev = trades[i - 1]
        curr = trades[i]
        gap_sec = int((curr.opened_at_utc - prev.closed_at_utc).total_seconds())
        if prev.realized_net_pnl < Decimal("0") and 0 <= gap_sec <= 900:
            revenge_count += 1
            revenge_pnl = q4(revenge_pnl + curr.realized_net_pnl)
            if curr.realized_net_pnl < Decimal("0"):
                revenge_losses += 1
            assert 240 <= gap_sec <= 720, f"Revenge trade gap {gap_sec}s outside 4-12 min window"
    assert revenge_count == 6, f"Expected exactly 6 revenge trades, got {revenge_count}"
    assert revenge_losses >= 4 and revenge_pnl < Decimal("0"), "Expected revenge trades to be mostly losing"

    # 4. Verify Lot-Size Spikes == 4 with Z >= 2.2 (and zero unintended Z >= 2.0)
    vols_by_sym: dict[str, list[Decimal]] = {}
    for t in trades:
        vols_by_sym.setdefault(t.symbol, []).append(t.opened_volume)
    assert set(vols_by_sym.keys()) == set(SYMBOL_SPECS.keys())
    stats_by_sym = {sym: compute_sample_stats_decimal(vols) for sym, vols in vols_by_sym.items()}
    spike_z_scores: list[Decimal] = []
    for t in trades:
        mean, std = stats_by_sym[t.symbol]
        if std > Decimal("0"):
            z = q4((t.opened_volume - mean) / std)
            if z >= Decimal("2.0000"):
                spike_z_scores.append(z)
    assert len(spike_z_scores) == 4, f"Expected exactly 4 lot spikes, got {len(spike_z_scores)}"
    assert all(z >= Decimal("2.2000") for z in spike_z_scores), f"Lot spike Z < 2.2: {spike_z_scores}"

    # 5. Verify Overtrading Days == 2 on Asia/Bangkok local calendar dates
    by_local_date: dict[date, list[TradeRecord]] = {}
    for t in trades:
        local_date = t.closed_at_utc.astimezone(BANGKOK_TZ).date()
        by_local_date.setdefault(local_date, []).append(t)
    counts_sorted = sorted(len(v) for v in by_local_date.values())
    mid = len(counts_sorted) // 2
    if len(counts_sorted) % 2 == 1:
        median_daily = Decimal(counts_sorted[mid]).quantize(Q2)
    else:
        median_daily = ((Decimal(counts_sorted[mid - 1]) + Decimal(counts_sorted[mid])) / Decimal("2")).quantize(Q2)
    threshold = max(Decimal("4"), median_daily * Decimal("2"))
    overtrading = [d for d, lst in by_local_date.items() if Decimal(len(lst)) > threshold]
    assert len(overtrading) == 2, f"Expected 2 overtrading days, got {len(overtrading)} (median={median_daily})"

    # 6. Verify Session edge & Holding bucket coverage
    pnl_by_session: dict[str, Decimal] = {s: ZERO4 for s in SESSION_ORDER}
    buckets_seen: set[str] = set()
    for t in trades:
        pnl_by_session[t.trading_session] = q4(pnl_by_session[t.trading_session] + t.realized_net_pnl)
        buckets_seen.add(t.holding_bucket)
    assert pnl_by_session["LONDON"] > Decimal("0")
    assert pnl_by_session["LONDON_NY_OVERLAP"] > Decimal("0")
    assert pnl_by_session["ASIA"] < Decimal("0")
    assert pnl_by_session["OFF_HOURS"] < Decimal("0")
    assert buckets_seen == set(HOLDING_BUCKET_ORDER), f"Missing holding buckets: {set(HOLDING_BUCKET_ORDER) - buckets_seen}"

    # 7. Verify Journal completeness ~85% and partial-close count >= 6
    tagged_count = sum(1 for t in trades if t.is_journal_tagged)
    assert 69 <= tagged_count <= 74, f"Expected ~85% tagged (~71/84), got {tagged_count}/84"
    partial_count = sum(1 for t in trades if t.is_partial_close)
    assert partial_count >= 6, f"Expected >= 6 partial closes, got {partial_count}"


# ---------------------------------------------------------------------------
# Mode 1: Offline 33-Column Gold CSV Export
# ---------------------------------------------------------------------------

def export_sample_csv(dataset: DemoDataset, output_path: Path) -> None:
    output_path.parent.mkdir(parents=True, exist_ok=True)
    with output_path.open("w", encoding="utf-8", newline="") as fh:
        writer = csv.writer(fh, lineterminator="\n")
        writer.writerow(CSV_HEADER)
        for trade in dataset.trades:
            row = trade.to_csv_row()
            assert len(row) == len(CSV_HEADER)
            writer.writerow(row)

    trades = dataset.trades
    net_pnl = q4(sum((t.realized_net_pnl for t in trades), ZERO4))
    tagged = sum(1 for t in trades if t.is_journal_tagged)
    partials = sum(1 for t in trades if t.is_partial_close)
    trading_deals = sum(len(t.deals) for t in trades)

    by_symbol: dict[str, int] = {}
    by_session: dict[str, tuple[int, Decimal]] = {s: (0, ZERO4) for s in SESSION_ORDER}
    for t in trades:
        by_symbol[t.symbol] = by_symbol.get(t.symbol, 0) + 1
        cnt, pnl = by_session[t.trading_session]
        by_session[t.trading_session] = (cnt + 1, q4(pnl + t.realized_net_pnl))

    print(f"Exported {len(trades)} closed trades ({len(CSV_HEADER)} columns) -> {output_path}")
    print(
        f"  Net PnL: ${fmt_dec(net_pnl, Q4)} | Final Balance: ${fmt_dec(dataset.final_balance, Q4)} | "
        f"Bronze Deals: {len(dataset.all_deals)} (Trading: {trading_deals}, Partial-Close Trades: {partials})"
    )
    print(f"  Journal Tagged: {tagged}/{len(trades)} ({fmt_dec(Decimal(tagged * 100) / Decimal(len(trades)), Q2)}%)")
    sym_summary = ", ".join(f"{k}:{v}" for k, v in sorted(by_symbol.items()))
    print(f"  Symbols: {sym_summary}")
    sess_summary = ", ".join(
        f"{s}:{by_session[s][0]} (${fmt_dec(by_session[s][1], Q2)})" for s in SESSION_ORDER
    )
    print(f"  Sessions: {sess_summary}")


# ---------------------------------------------------------------------------
# Mode 2: Live API Seed (Stdlib urllib Only — Never Logs Secrets/Tokens)
# ---------------------------------------------------------------------------

def http_json_request(
    method: str,
    url: str,
    body: dict[str, object] | None = None,
    headers: dict[str, str] | None = None,
    timeout_sec: int = 30,
) -> tuple[int, object]:
    """
    Execute an HTTP JSON request using urllib.request.
    NEVER prints or leaks request headers, passwords, JWTs, or integration tokens.
    """
    req_headers: dict[str, str] = {"Accept": "application/json"}
    if headers:
        req_headers.update(headers)

    payload_bytes: bytes | None = None
    if body is not None:
        req_headers["Content-Type"] = "application/json"
        payload_bytes = json.dumps(body, separators=(",", ":")).encode("utf-8")

    request = urllib.request.Request(url, data=payload_bytes, headers=req_headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=timeout_sec) as resp:
            raw = resp.read().decode("utf-8")
            parsed = json.loads(raw) if raw.strip() else {}
            return resp.status, parsed
    except urllib.error.HTTPError as err:
        raw_err = ""
        try:
            raw_err = err.read().decode("utf-8", errors="replace")
        except Exception:
            raw_err = ""
        try:
            parsed_err: object = json.loads(raw_err) if raw_err.strip() else {}
        except json.JSONDecodeError:
            parsed_err = {"raw": raw_err[:240]}
        return err.code, parsed_err
    except urllib.error.URLError as err:
        raise RuntimeError(f"Unable to reach API at {url}: {err.reason}") from err


def describe_api_error(status: int, payload: object) -> str:
    """Safe error formatter that only exposes non-sensitive API error fields."""
    if isinstance(payload, dict):
        code = payload.get("errorCode") or payload.get("error") or ""
        msg = payload.get("message") or payload.get("raw") or ""
        parts = [f"HTTP {status}"]
        if code:
            parts.append(str(code))
        if msg:
            parts.append(str(msg)[:240])
        return " - ".join(parts)
    return f"HTTP {status}"


def seed_live_api(dataset: DemoDataset, api_base: str, email: str, password: str) -> None:
    base = api_base.rstrip("/")

    # 1. Register or Login (keep JWT strictly in memory)
    print(f"==> 1. Authenticating demo user ({email})")
    status, reg_resp = http_json_request(
        "POST",
        f"{base}/api/v1/auth/register",
        body={"email": email, "password": password, "fullName": "Meridian Quant Demo"},
    )
    jwt_token: str | None = None
    if status in (200, 201) and isinstance(reg_resp, dict) and isinstance(reg_resp.get("accessToken"), str):
        jwt_token = str(reg_resp["accessToken"])
        print("    Registered new demo user.")
    elif status == 409:
        login_status, login_resp = http_json_request(
            "POST",
            f"{base}/api/v1/auth/login",
            body={"email": email, "password": password},
        )
        if login_status == 200 and isinstance(login_resp, dict) and isinstance(login_resp.get("accessToken"), str):
            jwt_token = str(login_resp["accessToken"])
            print("    Signed in as existing demo user.")
        else:
            raise RuntimeError(f"Authentication failed: {describe_api_error(login_status, login_resp)}")
    else:
        raise RuntimeError(f"Registration failed: {describe_api_error(status, reg_resp)}")

    auth_headers = {"Authorization": f"Bearer {jwt_token}"}

    # 2. Create or Find Account (ICMarketsSC-Demo / ****8877)
    print(f"==> 2. Provisioning MT5_SYNC account ({ACCOUNT_NAME} / {MT5_SERVER} / {MT5_LOGIN_MASKED})")
    status, acc_resp = http_json_request(
        "POST",
        f"{base}/api/v1/accounts",
        headers=auth_headers,
        body={
            "accountName": ACCOUNT_NAME,
            "brokerName": BROKER_NAME,
            "mt5Server": MT5_SERVER,
            "mt5Login": MT5_LOGIN,
            "accountType": "DEMO",
            "sourceType": "MT5_SYNC",
            "currency": ACCOUNT_CURRENCY,
            "timezone": ACCOUNT_TIMEZONE,
            "initialBalance": fmt_dec(INITIAL_BALANCE, Q4),
        },
    )
    account_id: str | None = None
    if status in (200, 201) and isinstance(acc_resp, dict) and isinstance(acc_resp.get("id"), str):
        account_id = str(acc_resp["id"])
        print(f"    Created account: {account_id}")
    elif status == 409:
        list_status, accounts = http_json_request("GET", f"{base}/api/v1/accounts", headers=auth_headers)
        if list_status != 200 or not isinstance(accounts, list):
            raise RuntimeError(f"Failed to list accounts: {describe_api_error(list_status, accounts)}")
        for acc in accounts:
            if (
                isinstance(acc, dict)
                and acc.get("accountStatus") == "ACTIVE"
                and acc.get("mt5Server") == MT5_SERVER
                and acc.get("mt5LoginMasked") == MT5_LOGIN_MASKED
            ):
                account_id = str(acc["id"])
                break
        if not account_id:
            raise RuntimeError(
                f"Failed to locate ACTIVE demo account after conflict: {describe_api_error(status, acc_resp)}"
            )
        print(f"    Found existing active account: {account_id}")
    else:
        raise RuntimeError(f"Failed to create demo account: {describe_api_error(status, acc_resp)}")

    # 3. Create or Rotate MT5 Integration Token (keep token strictly in memory)
    print("==> 3. Provisioning MT5 integration token (kept in memory only)")
    status, conn_resp = http_json_request(
        "POST",
        f"{base}/api/v1/mt5/connections",
        headers=auth_headers,
        body={"tradingAccountId": account_id, "initialImportDays": 90},
    )
    ea_token: str | None = None
    if status in (200, 201) and isinstance(conn_resp, dict) and isinstance(conn_resp.get("integrationToken"), str):
        ea_token = str(conn_resp["integrationToken"])
        print("    Created new MT5 connection.")
    else:
        get_status, existing_conn = http_json_request(
            "GET",
            f"{base}/api/v1/mt5/connections/account/{account_id}",
            headers=auth_headers,
        )
        if get_status != 200 or not isinstance(existing_conn, dict) or not existing_conn.get("id"):
            raise RuntimeError(f"Failed to fetch MT5 connection: {describe_api_error(get_status, existing_conn)}")
        integration_id = str(existing_conn["id"])
        rot_status, rot_resp = http_json_request(
            "POST",
            f"{base}/api/v1/mt5/connections/{integration_id}/rotate",
            headers=auth_headers,
        )
        if rot_status != 200 or not isinstance(rot_resp, dict) or not isinstance(rot_resp.get("integrationToken"), str):
            raise RuntimeError(f"Failed to rotate MT5 integration token: {describe_api_error(rot_status, rot_resp)}")
        ea_token = str(rot_resp["integrationToken"])
        print("    Rotated existing MT5 integration token.")

    ea_headers = {"X-Integration-Token": ea_token}

    # 4. Ingest Bronze Deals in chunks of <= 100
    chunk_size = 100
    all_deal_payloads = [d.to_sync_payload() for d in dataset.all_deals]
    total_inserted = 0
    total_duplicates = 0
    total_chunks = (len(all_deal_payloads) + chunk_size - 1) // chunk_size
    print(f"==> 4. Syncing {len(all_deal_payloads)} deals across {total_chunks} batch(es) (max {chunk_size}/batch)")

    for chunk_idx in range(total_chunks):
        chunk = all_deal_payloads[chunk_idx * chunk_size : (chunk_idx + 1) * chunk_size]
        status, batch_resp = http_json_request(
            "POST",
            f"{base}/api/v1/mt5/sync/batches",
            headers=ea_headers,
            body={
                "mt5Server": MT5_SERVER,
                "mt5Login": MT5_LOGIN,
                "serverUtcOffsetSec": SERVER_UTC_OFFSET_SEC,
                "accountMarginMode": ACCOUNT_MARGIN_MODE,
                "eaVersion": EA_VERSION,
                "deals": chunk,
            },
        )
        if status != 200 or not isinstance(batch_resp, dict):
            raise RuntimeError(f"Batch {chunk_idx + 1} failed: {describe_api_error(status, batch_resp)}")
        inserted = int(batch_resp.get("insertedCount", 0))
        duplicates = int(batch_resp.get("duplicateCount", 0))
        rejected = int(batch_resp.get("rejectedCount", 0))
        total_inserted += inserted
        total_duplicates += duplicates
        print(
            f"    Batch {chunk_idx + 1}/{total_chunks}: "
            f"sent={len(chunk)}, inserted={inserted}, duplicates={duplicates}, rejected={rejected}"
        )
        if rejected > 0:
            raise RuntimeError(f"Batch {chunk_idx + 1} had {rejected} rejected deal(s): {batch_resp.get('validationErrors')}")

    print(f"    Total synced: inserted={total_inserted}, duplicates={total_duplicates}")

    # 5. Send Heartbeat with Final Balance & Equity
    print(f"==> 5. Sending MT5 heartbeat (balance/equity=${fmt_dec(dataset.final_balance, Q4)})")
    hb_status, hb_resp = http_json_request(
        "POST",
        f"{base}/api/v1/mt5/sync/heartbeat",
        headers=ea_headers,
        body={
            "mt5Server": MT5_SERVER,
            "mt5Login": MT5_LOGIN,
            "balance": fmt_dec(dataset.final_balance, Q4),
            "equity": fmt_dec(dataset.final_equity, Q4),
            "serverUtcOffsetSec": SERVER_UTC_OFFSET_SEC,
            "accountMarginMode": ACCOUNT_MARGIN_MODE,
            "eaVersion": EA_VERSION,
        },
    )
    if hb_status != 200:
        raise RuntimeError(f"Heartbeat failed: {describe_api_error(hb_status, hb_resp)}")
    print("    Heartbeat acknowledged.")

    # 6. Fetch Normalized Silver Trades & PATCH Journal Metadata by mt5PositionId
    print("==> 6. Enriching Silver trades with journal tags, ratings, and initial risk")
    trade_spec_by_pos = {t.mt5_position_id: t for t in dataset.trades}
    fetched_trades: list[dict[str, object]] = []
    page = 0
    while True:
        query = urllib.parse.urlencode({"accountId": account_id, "page": page, "size": 100})
        t_status, t_resp = http_json_request("GET", f"{base}/api/v1/trades?{query}", headers=auth_headers)
        if t_status != 200 or not isinstance(t_resp, dict):
            raise RuntimeError(f"Failed to list trades (page {page}): {describe_api_error(t_status, t_resp)}")
        content = t_resp.get("content")
        if isinstance(content, list):
            fetched_trades.extend(item for item in content if isinstance(item, dict))
        total_pages = int(t_resp.get("totalPages", 1))
        page += 1
        if page >= total_pages or not content:
            break

    patched = 0
    skipped_untagged = 0
    skipped_already_synced = 0
    for item in fetched_trades:
        pos_id = str(item.get("mt5PositionId", ""))
        spec = trade_spec_by_pos.get(pos_id)
        if spec is None:
            continue
        if not spec.is_journal_tagged:
            skipped_untagged += 1
            continue

        # Idempotent skip if already patched with matching tags & risk
        existing_risk = item.get("initialRiskAmount")
        desired_risk = fmt_dec(spec.initial_risk_amount, Q4) if spec.initial_risk_amount is not None else None
        if (
            item.get("strategyTag") == spec.strategy_tag
            and item.get("emotionTag") == spec.emotion_tag
            and item.get("mistakeTags") == spec.mistake_tags
            and item.get("rating") == spec.rating
            and existing_risk == desired_risk
        ):
            skipped_already_synced += 1
            continue

        trade_id = str(item["id"])
        patch_body: dict[str, object] = {
            "version": str(item["version"]),
            "strategyTag": spec.strategy_tag,
            "emotionTag": spec.emotion_tag,
            "rating": spec.rating,
        }
        if spec.mistake_tags is not None:
            patch_body["mistakeTags"] = spec.mistake_tags
        if spec.journal_notes is not None:
            patch_body["journalNotes"] = spec.journal_notes
        if desired_risk is not None:
            patch_body["initialRiskAmount"] = desired_risk

        p_status, p_resp = http_json_request(
            "PATCH",
            f"{base}/api/v1/trades/{trade_id}/journal",
            headers=auth_headers,
            body=patch_body,
        )
        if p_status != 200:
            raise RuntimeError(
                f"Failed to patch journal for trade {trade_id}: {describe_api_error(p_status, p_resp)}"
            )
        patched += 1

    print(
        f"    Fetched {len(fetched_trades)} trade(s): "
        f"patched={patched}, already_tagged={skipped_already_synced}, intentionally_untagged={skipped_untagged}"
    )

    # 7. Refresh Gold Mart & Print Data Quality + Reconciliation Summary
    print("==> 7. Refreshing Gold Analytics Mart & Data Quality Snapshot")
    r_status, dq = http_json_request(
        "POST",
        f"{base}/api/v1/intelligence/accounts/{account_id}/refresh",
        headers=auth_headers,
    )
    if r_status != 200 or not isinstance(dq, dict):
        raise RuntimeError(f"Gold mart refresh failed: {describe_api_error(r_status, dq)}")

    print("\n=== Meridian Quant Data Intelligence Seed Summary ===")
    print(f"  Account:               {dq.get('accountName')} ({dq.get('accountId')})")
    print(
        f"  Medallion Row Counts:  Bronze={dq.get('bronzeDealCount')} deals | "
        f"Silver={dq.get('silverTradeCount')} trades | "
        f"Allocations={dq.get('allocationRowCount')} | "
        f"Gold Daily Mart={dq.get('goldDailyRowCount')} days"
    )
    print(
        f"  Lineage Integrity:     Unallocated={dq.get('unallocatedTradingDeals')} | "
        f"Incomplete Trades={dq.get('incompleteTradeCount')}"
    )
    print(
        f"  PnL Reconciliation:    Bronze=${dq.get('bronzeNetPnl')} | "
        f"Silver=${dq.get('silverNetPnl')} | "
        f"Diff=${dq.get('reconciliationDiff')} | "
        f"Passed={dq.get('reconciliationPassed')}"
    )
    print(
        f"  Data Quality Scores:   Overall={dq.get('overallQualityScore')}/100 "
        f"(Accuracy={dq.get('accuracyScore')}, Lineage={dq.get('lineageScore')}, "
        f"Completeness={dq.get('completenessScore')}, Freshness={dq.get('freshnessScore')})"
    )
    print(f"  Journal Completeness:  {dq.get('journalCompletenessPct')}%")


# ---------------------------------------------------------------------------
# CLI Entrypoint
# ---------------------------------------------------------------------------

def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Deterministic Meridian Quant Data Intelligence Demo Generator & MT5 API Seeder."
    )
    parser.add_argument(
        "--export-sample-csv",
        type=Path,
        default=None,
        help="Write the 33-column vw_gold_trade_fact sample CSV to this path and exit 0 (offline mode).",
    )
    parser.add_argument(
        "--api-base",
        default="http://localhost:8080",
        help="Backend API base URL for live seed mode (default: http://localhost:8080).",
    )
    parser.add_argument(
        "--email",
        default="intel.demo@tradingjournal.local",
        help="Demo account email for live seed mode (default: intel.demo@tradingjournal.local).",
    )
    parser.add_argument(
        "--password",
        default=os.environ.get("DEMO_PASSWORD", "DemoPass!2026"),
        help="Demo account password (defaults to DEMO_PASSWORD env var or built-in local demo password).",
    )
    parser.add_argument(
        "--anchor-date",
        default=None,
        help="Optional UTC anchor date (YYYY-MM-DD). Defaults to the most recent Monday 00:00 UTC.",
    )
    return parser.parse_args(argv)


def resolve_anchor_midnight_utc(
    anchor_date_str: str | None,
    now_utc: datetime | None = None,
) -> datetime:
    if anchor_date_str:
        parsed = date.fromisoformat(anchor_date_str)
        return datetime.combine(parsed, time(0, 0), tzinfo=timezone.utc)
    ref_utc = (now_utc or datetime.now(timezone.utc)).astimezone(timezone.utc)
    midnight = ref_utc.replace(hour=0, minute=0, second=0, microsecond=0)
    return midnight - timedelta(days=midnight.weekday())


def main(argv: list[str]) -> int:
    args = parse_args(argv)
    anchor_midnight_utc = resolve_anchor_midnight_utc(args.anchor_date)
    dataset = generate_dataset(anchor_midnight_utc)

    if args.export_sample_csv is not None:
        export_sample_csv(dataset, args.export_sample_csv)
        return 0

    seed_live_api(
        dataset=dataset,
        api_base=args.api_base,
        email=args.email,
        password=args.password,
    )
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        sys.exit(1)
