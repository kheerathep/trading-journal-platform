package com.tradingjournal.platform.trade.dto;

import com.tradingjournal.platform.trade.Trade;
import com.tradingjournal.platform.trade.TradeDealAllocation;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;

public record TradeDetailResponse(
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
    String journalNotes,
    Integer rating,
    Instant createdAt,
    Instant updatedAt,
    List<TradeDealAllocationResponse> deals
) {
    public static TradeDetailResponse from(Trade trade, List<TradeDealAllocation> allocations) {
        return new TradeDetailResponse(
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
            trade.getJournalNotes(),
            trade.getRating(),
            trade.getCreatedAt(),
            trade.getUpdatedAt(),
            allocations.stream().map(TradeDealAllocationResponse::from).toList()
        );
    }
}
