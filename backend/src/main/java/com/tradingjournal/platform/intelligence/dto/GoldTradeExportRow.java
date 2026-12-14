package com.tradingjournal.platform.intelligence.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record GoldTradeExportRow(
    String tradeId,
    String tradingAccountId,
    String accountName,
    String currency,
    String timezone,
    String symbol,
    String direction,
    String status,
    Instant openedAtUtc,
    Instant closedAtUtc,
    BigDecimal openedVolume,
    BigDecimal closedVolume,
    BigDecimal avgEntryPrice,
    BigDecimal avgExitPrice,
    BigDecimal realizedGrossPnl,
    BigDecimal commissionTotal,
    BigDecimal swapTotal,
    BigDecimal feeTotal,
    BigDecimal realizedNetPnl,
    BigDecimal initialRiskAmount,
    BigDecimal rMultiple,
    String strategyTag,
    String emotionTag,
    String mistakeTags,
    Integer rating,
    String tradingSession,
    Integer openHourUtc,
    Integer openDayOfWeek,
    Long holdingDurationSec,
    String holdingBucket,
    String outcome,
    BigDecimal totalCostAbs,
    boolean journalTagged
) {
}
