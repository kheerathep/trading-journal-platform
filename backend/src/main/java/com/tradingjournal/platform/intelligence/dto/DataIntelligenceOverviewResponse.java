package com.tradingjournal.platform.intelligence.dto;

import java.time.Instant;
import java.util.List;

public record DataIntelligenceOverviewResponse(
    String accountId,
    String accountName,
    String currency,
    String timezone,
    Instant fromUtc,
    Instant toUtc,
    QuantMetricsResponse quant,
    List<DimensionSliceResponse> bySession,
    List<DimensionSliceResponse> bySymbol,
    List<DimensionSliceResponse> byStrategy,
    List<DimensionSliceResponse> byEmotion,
    List<DimensionSliceResponse> byHoldingBucket,
    List<HeatmapCellResponse> heatmap,
    AnomalySummaryResponse anomalies
) {
}
