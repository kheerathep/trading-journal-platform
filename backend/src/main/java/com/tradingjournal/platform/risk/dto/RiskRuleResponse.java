package com.tradingjournal.platform.risk.dto;

import com.tradingjournal.platform.risk.RiskRule;

import java.math.BigDecimal;
import java.time.Instant;

public record RiskRuleResponse(
    String id,
    String tradingAccountId,
    RiskRule.RuleType ruleType,
    BigDecimal thresholdValue,
    BigDecimal warningRatio,
    boolean active,
    String notifyChannels,
    Instant createdAt,
    Instant updatedAt
) {
    public static RiskRuleResponse from(RiskRule rule) {
        return new RiskRuleResponse(
            rule.getId(),
            rule.getTradingAccount().getId(),
            rule.getRuleType(),
            rule.getThresholdValue(),
            rule.getWarningRatio(),
            rule.isActive(),
            rule.getNotifyChannels(),
            rule.getCreatedAt(),
            rule.getUpdatedAt()
        );
    }
}
