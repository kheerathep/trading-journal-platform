package com.tradingjournal.platform.analytics.dto;

import java.math.BigDecimal;
import java.util.List;

public record MonthlyCalendarPnlResponse(
    String tradingAccountId,
    int year,
    int month,
    String timezone,
    String currency,
    BigDecimal monthlyNetPnl,
    int totalClosedTrades,
    int tradingDays,
    int winningDays,
    int losingDays,
    int breakevenDays,
    BigDecimal bestDayPnl,
    BigDecimal worstDayPnl,
    List<DailyCalendarPnlResponse> days
) {
}
