package com.tradingjournal.platform.mt5.dto;

/**
 * Returned only on integration creation or token rotation; {@code integrationToken} is shown once.
 */
public record Mt5ConnectionTokenResponse(
    String integrationToken,
    Mt5ConnectionResponse connection
) {
}
