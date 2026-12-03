package com.tradingjournal.platform.risk.dto;

import com.tradingjournal.platform.risk.RiskRule;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public record CreateRiskRuleRequest(
    @NotNull(message = "Rule type is required")
    RiskRule.RuleType ruleType,

    @NotNull(message = "Threshold value is required")
    @DecimalMin(value = "0.0001", message = "Threshold value must be positive")
    @Digits(integer = 15, fraction = 4)
    BigDecimal thresholdValue,

    @DecimalMin(value = "0.0100", message = "Warning ratio must be between 0.01 and 0.99")
    @DecimalMax(value = "0.9900", message = "Warning ratio must be between 0.01 and 0.99")
    @Digits(integer = 1, fraction = 4)
    BigDecimal warningRatio,

    Boolean active,

    @Size(max = 120, message = "Notify channels must not exceed 120 characters")
    String notifyChannels
) {
}
