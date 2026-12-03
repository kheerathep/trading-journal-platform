package com.tradingjournal.platform.trade.dto;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public record UpdateTradeJournalRequest(
    @NotNull(message = "Version is required for optimistic locking")
    Long version,

    @Size(max = 100, message = "Strategy tag must not exceed 100 characters")
    String strategyTag,

    @Size(max = 100, message = "Emotion tag must not exceed 100 characters")
    String emotionTag,

    @Size(max = 500, message = "Mistake tags must not exceed 500 characters")
    String mistakeTags,

    @Size(max = 10000, message = "Journal notes must not exceed 10000 characters")
    String journalNotes,

    @Min(value = 1, message = "Rating must be between 1 and 5")
    @Max(value = 5, message = "Rating must be between 1 and 5")
    Integer rating,

    @DecimalMin(value = "0.0001", message = "Initial risk amount must be positive")
    @Digits(integer = 15, fraction = 4, message = "Initial risk amount exceeds DECIMAL(19,4)")
    BigDecimal initialRiskAmount
) {
}
