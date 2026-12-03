package com.tradingjournal.platform.mt5;

public record EaTokenPrincipal(
    String integrationId,
    String tradingAccountId,
    String userId
) {
}
