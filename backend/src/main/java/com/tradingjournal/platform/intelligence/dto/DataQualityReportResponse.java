package com.tradingjournal.platform.intelligence.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record DataQualityReportResponse(
    String accountId,
    String accountName,
    String currency,
    int bronzeDealCount,
    int silverTradeCount,
    int goldDailyRowCount,
    int allocationRowCount,
    int unallocatedTradingDeals,
    int incompleteTradeCount,
    BigDecimal bronzeNetPnl,
    BigDecimal silverNetPnl,
    BigDecimal reconciliationDiff,
    boolean reconciliationPassed,
    BigDecimal journalCompletenessPct,
    Long ingestionLagSeconds,
    Instant lastSyncAtUtc,
    Instant lastMartRefreshAtUtc,
    BigDecimal accuracyScore,
    BigDecimal lineageScore,
    BigDecimal completenessScore,
    BigDecimal freshnessScore,
    BigDecimal overallQualityScore,
    List<DataQualitySnapshotResponse> recentSnapshots
) {
}
