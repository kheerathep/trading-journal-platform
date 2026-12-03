package com.tradingjournal.platform.mt5.dto;

public record DealValidationError(
    int index,
    String externalDealTicket,
    String field,
    String message
) {
}
