package com.tradingjournal.platform.risk;

/**
 * Published inside the alert-creation transaction and consumed AFTER_COMMIT to enrich digest + send webhook.
 */
public record RiskAlertCreatedEvent(
    String alertId,
    String tradingAccountId,
    String notifyChannels
) {
}
