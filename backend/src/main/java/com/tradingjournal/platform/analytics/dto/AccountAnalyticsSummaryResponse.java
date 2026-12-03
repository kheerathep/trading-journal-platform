package com.tradingjournal.platform.analytics.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record AccountAnalyticsSummaryResponse(
    String tradingAccountId,
    Instant fromUtc,
    Instant toUtc,
    int totalClosedTrades,
    int winningTrades,
    int losingTrades,
    int breakevenTrades,
    int openTrades,
    int incompleteTrades,
    BigDecimal winRatePct,
    BigDecimal profitFactor,
    BigDecimal expectancy,
    BigDecimal netPnl,
    BigDecimal grossProfit,
    BigDecimal grossLossAbs,
    BigDecimal avgWin,
    BigDecimal avgLossAbs,
    BigDecimal maxDrawdownPct,
    BigDecimal currentEquity,
    BigDecimal totalNetCashFlow
) {
}
