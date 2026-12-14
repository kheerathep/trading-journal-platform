package com.tradingjournal.platform.intelligence.dto;

import java.math.BigDecimal;
import java.util.List;

public record AnomalySummaryResponse(
    int revengeTradeCount,
    BigDecimal revengeNetPnl,
    BigDecimal nonRevengeNetPnl,
    int lotSpikeCount,
    BigDecimal lotSpikeNetPnl,
    int overtradingDayCount,
    BigDecimal overtradingNetPnl,
    BigDecimal medianDailyTrades,
    List<FlaggedTradeSampleResponse> flaggedSamples
) {
}
