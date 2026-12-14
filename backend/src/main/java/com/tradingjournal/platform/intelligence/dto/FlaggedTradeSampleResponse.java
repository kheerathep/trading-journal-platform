package com.tradingjournal.platform.intelligence.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record FlaggedTradeSampleResponse(
    String tradeId,
    String symbol,
    String direction,
    Instant openedAtUtc,
    Instant closedAtUtc,
    BigDecimal openedVolume,
    BigDecimal realizedNetPnl,
    String anomalyType,
    BigDecimal metricValue,
    String reason
) {
}
