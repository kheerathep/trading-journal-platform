package com.tradingjournal.platform.intelligence.dto;

import java.math.BigDecimal;

public record QuantMetricsResponse(
    int closedTradeCount,
    BigDecimal netPnl,
    BigDecimal grossProfit,
    BigDecimal grossLossAbs,
    BigDecimal winRatePct,
    BigDecimal profitFactor,
    BigDecimal payoffRatio,
    BigDecimal expectancy,
    BigDecimal kellyFractionPct,
    BigDecimal halfKellyFractionPct,
    BigDecimal tradeSharpeRatio,
    BigDecimal tradeSortinoRatio,
    BigDecimal recoveryFactor,
    BigDecimal costDragPct,
    BigDecimal totalCostAbs,
    int maxWinStreak,
    int maxLossStreak,
    long avgHoldingSeconds
) {
}
