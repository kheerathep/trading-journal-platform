package com.tradingjournal.platform.trade.dto;

import com.tradingjournal.platform.trade.Trade;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;

public record TradeSummaryResponse(
    String id,
    String tradingAccountId,
    BigInteger mt5PositionId,
    int legNo,
    Long version,
    Trade.SourceType sourceType,
    String symbol,
    Trade.Direction direction,
    Trade.Status status,
    Instant openedAtUtc,
    Instant closedAtUtc,
    BigDecimal avgEntryPrice,
    BigDecimal avgExitPrice,
    BigDecimal openedVolume,
    BigDecimal closedVolume,
    BigDecimal remainingVolume,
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
    Integer rating
) {
    public static TradeSummaryResponse from(Trade trade) {
        return new TradeSummaryResponse(
            trade.getId(),
            trade.getTradingAccount().getId(),
            trade.getMt5PositionId(),
            trade.getLegNo(),
            trade.getVersion(),
            trade.getSourceType(),
            trade.getSymbol(),
            trade.getDirection(),
            trade.getStatus(),
            trade.getOpenedAtUtc(),
            trade.getClosedAtUtc(),
            trade.getAvgEntryPrice(),
            trade.getAvgExitPrice(),
            trade.getOpenedVolume(),
            trade.getClosedVolume(),
            trade.getRemainingVolume(),
            trade.getRealizedGrossPnl(),
            trade.getCommissionTotal(),
            trade.getSwapTotal(),
            trade.getFeeTotal(),
            trade.getRealizedNetPnl(),
            trade.getInitialRiskAmount(),
            trade.getRMultiple(),
            trade.getStrategyTag(),
            trade.getEmotionTag(),
            trade.getMistakeTags(),
            trade.getRating()
        );
    }
}
