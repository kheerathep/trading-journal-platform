package com.tradingjournal.platform.analytics.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record EquityPointResponse(
    Instant timestampUtc,
    String eventType,
    String referenceId,
    BigDecimal deltaAmount,
    BigDecimal equity,
    BigDecimal drawdownAmount,
    BigDecimal drawdownPct
) {
}
