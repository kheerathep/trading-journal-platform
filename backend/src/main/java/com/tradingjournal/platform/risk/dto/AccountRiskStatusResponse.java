package com.tradingjournal.platform.risk.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record AccountRiskStatusResponse(
    String tradingAccountId,
    String timezone,
    String currency,
    LocalDate localDate,
    BigDecimal startOfDayBalance,
    BigDecimal todayRealizedNetPnl,
    BigDecimal todayDailyLossAmt,
    BigDecimal todayDailyLossPct,
    int todayClosedTrades,
    int currentConsecutiveLosses,
    List<RiskRuleProgressResponse> rules
) {
}
