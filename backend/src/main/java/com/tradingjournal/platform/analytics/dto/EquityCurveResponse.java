package com.tradingjournal.platform.analytics.dto;

import java.math.BigDecimal;
import java.util.List;

public record EquityCurveResponse(
    String tradingAccountId,
    BigDecimal startingBalance,
    BigDecimal currentEquity,
    BigDecimal maxDrawdownPct,
    BigDecimal totalNetCashFlow,
    List<EquityPointResponse> points
) {
}
