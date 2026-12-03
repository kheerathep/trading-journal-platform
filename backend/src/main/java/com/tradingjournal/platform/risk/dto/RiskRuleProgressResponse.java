package com.tradingjournal.platform.risk.dto;

import com.tradingjournal.platform.risk.RiskRule;

import java.math.BigDecimal;

public record RiskRuleProgressResponse(
    String ruleId,
    RiskRule.RuleType ruleType,
    boolean active,
    BigDecimal thresholdValue,
    BigDecimal warningRatio,
    BigDecimal usedValue,
    BigDecimal remainingValue,
    BigDecimal usedPct,
    String status
) {
}
