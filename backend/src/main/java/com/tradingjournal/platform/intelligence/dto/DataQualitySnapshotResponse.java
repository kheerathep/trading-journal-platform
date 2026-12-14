package com.tradingjournal.platform.intelligence.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record DataQualitySnapshotResponse(
    String id,
    int bronzeDealCount,
    int silverTradeCount,
    int goldDailyRowCount,
    int unallocatedTradingDeals,
    int incompleteTradeCount,
    BigDecimal bronzeNetPnl,
    BigDecimal silverNetPnl,
    BigDecimal reconciliationDiff,
    boolean reconciliationPassed,
    BigDecimal journalCompletenessPct,
    Long ingestionLagSeconds,
    BigDecimal overallQualityScore,
    Instant evaluatedAtUtc
) {
}
