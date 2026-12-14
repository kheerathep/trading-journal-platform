package com.tradingjournal.platform.intelligence.dto;

import java.math.BigDecimal;

public record DimensionSliceResponse(
    String key,
    int tradeCount,
    int winningTrades,
    int losingTrades,
    int breakevenTrades,
    BigDecimal winRatePct,
    BigDecimal netPnl,
    BigDecimal grossProfit,
    BigDecimal grossLossAbs,
    BigDecimal profitFactor,
    BigDecimal expectancy,
    BigDecimal totalVolume,
    long avgHoldingSeconds
) {
}
