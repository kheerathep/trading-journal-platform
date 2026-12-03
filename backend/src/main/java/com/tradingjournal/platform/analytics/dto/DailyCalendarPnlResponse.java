package com.tradingjournal.platform.analytics.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record DailyCalendarPnlResponse(
    LocalDate date,
    Instant dayStartUtc,
    Instant dayEndUtc,
    BigDecimal netPnl,
    BigDecimal grossProfit,
    BigDecimal grossLossAbs,
    int tradeCount,
    int winningTrades,
    int losingTrades,
    int breakevenTrades,
    BigDecimal winRatePct
) {
}
