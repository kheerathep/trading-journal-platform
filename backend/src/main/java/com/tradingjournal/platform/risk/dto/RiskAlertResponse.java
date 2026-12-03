package com.tradingjournal.platform.risk.dto;

import com.tradingjournal.platform.risk.RiskAlert;
import com.tradingjournal.platform.risk.RiskRule;

import java.math.BigDecimal;
import java.time.Instant;

public record RiskAlertResponse(
    String id,
    String tradingAccountId,
    String accountName,
    String riskRuleId,
    RiskRule.RuleType ruleType,
    String alertType,
    RiskAlert.Severity severity,
    String periodKey,
    BigDecimal observedValue,
    BigDecimal thresholdValue,
    String title,
    String details,
    String aiSummary,
    RiskAlert.AlertStatus alertStatus,
    RiskAlert.DeliveryStatus deliveryStatus,
    int deliveryAttempts,
    String lastDeliveryError,
    Instant triggeredAtUtc,
    Instant acknowledgedAtUtc
) {
    public static RiskAlertResponse from(RiskAlert alert) {
        return new RiskAlertResponse(
            alert.getId(),
            alert.getTradingAccount().getId(),
            alert.getTradingAccount().getAccountName(),
            alert.getRiskRule().getId(),
            alert.getRiskRule().getRuleType(),
            alert.getAlertType(),
            alert.getSeverity(),
            alert.getPeriodKey(),
            alert.getObservedValue(),
            alert.getThresholdValue(),
            alert.getTitle(),
            alert.getDetails(),
            alert.getAiSummary(),
            alert.getAlertStatus(),
            alert.getDeliveryStatus(),
            alert.getDeliveryAttempts(),
            alert.getLastDeliveryError(),
            alert.getTriggeredAtUtc(),
            alert.getAcknowledgedAtUtc()
        );
    }
}
