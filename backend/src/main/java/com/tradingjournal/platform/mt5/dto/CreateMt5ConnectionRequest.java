package com.tradingjournal.platform.mt5.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record CreateMt5ConnectionRequest(
    @NotBlank(message = "Trading account ID is required")
    String tradingAccountId,

    @Min(value = 1, message = "Initial import days must be at least 1")
    @Max(value = 3650, message = "Initial import days must not exceed 3650")
    Integer initialImportDays
) {
}
