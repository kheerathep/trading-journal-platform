package com.tradingjournal.platform.intelligence.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record DailyMartRowResponse(
    LocalDate tradeDateLocal,
    int closedTradeCount,
    int winningTrades,
    int losingTrades,
    int breakevenTrades,
    BigDecimal grossProfit,
    BigDecimal grossLossAbs,
    BigDecimal netPnl,
    BigDecimal commissionTotal,
    BigDecimal swapTotal,
    BigDecimal feeTotal,
    BigDecimal totalVolume,
    long avgHoldingSeconds,
    BigDecimal avgRMultiple,
    int taggedTradeCount,
    int revengeTradeCount,
    int lotSpikeTradeCount,
    Instant refreshedAtUtc
) {
}
