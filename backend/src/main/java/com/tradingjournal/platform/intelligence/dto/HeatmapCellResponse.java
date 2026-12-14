package com.tradingjournal.platform.intelligence.dto;

import java.math.BigDecimal;

public record HeatmapCellResponse(
    int dayOfWeek,
    int hourOfDay,
    int tradeCount,
    int winningTrades,
    BigDecimal netPnl,
    BigDecimal winRatePct
) {
}
