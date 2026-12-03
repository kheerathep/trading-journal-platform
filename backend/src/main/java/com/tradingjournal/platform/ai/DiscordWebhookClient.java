package com.tradingjournal.platform.ai;

import java.util.Map;

public interface DiscordWebhookClient {

    void postWebhook(String webhookUrl, Map<String, Object> payload);
}
