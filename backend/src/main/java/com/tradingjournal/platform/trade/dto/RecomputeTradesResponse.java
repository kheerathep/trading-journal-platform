package com.tradingjournal.platform.trade.dto;

public record RecomputeTradesResponse(
    String tradingAccountId,
    int positionsRecomputed,
    int totalTrades
) {
}
