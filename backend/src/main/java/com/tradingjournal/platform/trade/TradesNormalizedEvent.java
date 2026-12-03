package com.tradingjournal.platform.trade;

/**
 * Published after TradeNormalizationService commits updated trades, triggering post-commit risk evaluation.
 */
public record TradesNormalizedEvent(
    String tradingAccountId,
    int positionsProcessed
) {
}
