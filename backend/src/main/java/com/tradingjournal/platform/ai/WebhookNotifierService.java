package com.tradingjournal.platform.ai;

import com.tradingjournal.platform.risk.RiskAlert;
import com.tradingjournal.platform.risk.RiskAlertRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.util.*;

@Slf4j
@Service
public class WebhookNotifierService {

    private static final int MAX_ATTEMPTS = 3;
    private static final Set<String> ALLOWED_DISCORD_HOSTS = Set.of("discord.com", "discordapp.com");

    private final RiskAlertRepository riskAlertRepository;
    private final DiscordWebhookClient discordWebhookClient;
    private final TransactionTemplate transactionTemplate;
    private final String discordWebhookUrl;
    private final long retryBackoffMs;

    public WebhookNotifierService(
        RiskAlertRepository riskAlertRepository,
        DiscordWebhookClient discordWebhookClient,
        TransactionTemplate transactionTemplate,
        @Value("${app.notifications.discord.webhook-url:}") String discordWebhookUrl,
        @Value("${app.notifications.discord.retry-backoff-ms:500}") long retryBackoffMs
    ) {
        this.riskAlertRepository = riskAlertRepository;
        this.discordWebhookClient = discordWebhookClient;
        this.transactionTemplate = transactionTemplate;
        this.discordWebhookUrl = discordWebhookUrl != null ? discordWebhookUrl.trim() : "";
        this.retryBackoffMs = Math.max(0L, retryBackoffMs);
    }

    @Async("riskNotificationExecutor")
    public void dispatchAlertWebhook(String alertId) {
        RiskAlert alert = transactionTemplate.execute(status ->
            riskAlertRepository.findByIdWithAccountAndRule(alertId).orElse(null)
        );
        if (alert == null) {
            return;
        }

        if (!isDiscordChannelEnabled(alert.getRiskRule().getNotifyChannels()) || discordWebhookUrl.isBlank()) {
            updateDeliveryState(alertId, RiskAlert.DeliveryStatus.SKIPPED, 0, null);
            return;
        }

        if (!isAllowedDiscordWebhookUrl(discordWebhookUrl)) {
            log.warn("Discord webhook delivery blocked for alert {}: webhook URL failed HTTPS host allowlist check", alertId);
            updateDeliveryState(
                alertId,
                RiskAlert.DeliveryStatus.FAILED,
                0,
                "Configured Discord webhook URL failed HTTPS host allowlist validation"
            );
            return;
        }

        Map<String, Object> payload = buildDiscordPayload(alert);
        String lastError = null;

        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                discordWebhookClient.postWebhook(discordWebhookUrl, payload);
                updateDeliveryState(alertId, RiskAlert.DeliveryStatus.SENT, attempt, null);
                return;
            } catch (Exception ex) {
                lastError = sanitizeErrorMessage(ex);
                log.warn("Discord webhook attempt {}/{} failed for alert {}: {}", attempt, MAX_ATTEMPTS, alertId, lastError);
                if (attempt < MAX_ATTEMPTS && retryBackoffMs > 0) {
                    try {
                        Thread.sleep(retryBackoffMs * attempt);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        updateDeliveryState(alertId, RiskAlert.DeliveryStatus.FAILED, attempt, "Webhook retry interrupted");
                        return;
                    }
                }
            }
        }

        updateDeliveryState(alertId, RiskAlert.DeliveryStatus.FAILED, MAX_ATTEMPTS, lastError);
    }

    Map<String, Object> buildDiscordPayload(RiskAlert alert) {
        String contentBody = "**" + alert.getTitle() + "**\n" + alert.getDetails();
        if (alert.getAiSummary() != null && !alert.getAiSummary().isBlank()) {
            contentBody += "\n\n" + alert.getAiSummary();
        }
        if (contentBody.length() > 1900) {
            contentBody = contentBody.substring(0, 1897) + "...";
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("content", contentBody);
        // Explicitly disable @everyone, @here, role, and user mentions (Q2 security invariant).
        payload.put("allowed_mentions", Map.of("parse", List.of()));
        return payload;
    }

    boolean isAllowedDiscordWebhookUrl(String url) {
        try {
            URI uri = URI.create(url);
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            String host = uri.getHost();
            if (host == null || !ALLOWED_DISCORD_HOSTS.contains(host.toLowerCase(Locale.ROOT))) {
                return false;
            }
            String path = uri.getPath();
            return path != null && path.startsWith("/api/webhooks/");
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private boolean isDiscordChannelEnabled(String notifyChannels) {
        if (notifyChannels == null || notifyChannels.isBlank()) {
            return false;
        }
        return Arrays.stream(notifyChannels.split(","))
            .map(s -> s.trim().toUpperCase(Locale.ROOT))
            .anyMatch("DISCORD"::equals);
    }

    private void updateDeliveryState(
        String alertId,
        RiskAlert.DeliveryStatus status,
        int attempts,
        String errorMessage
    ) {
        transactionTemplate.executeWithoutResult(tx ->
            riskAlertRepository.findById(alertId).ifPresent(al -> {
                al.setDeliveryStatus(status);
                al.setDeliveryAttempts(attempts);
                al.setLastDeliveryError(errorMessage);
                riskAlertRepository.save(al);
            })
        );
    }

    private String sanitizeErrorMessage(Exception ex) {
        String msg = ex.getClass().getSimpleName();
        if (ex.getMessage() != null && !ex.getMessage().isBlank()) {
            String cleaned = ex.getMessage();
            if (!discordWebhookUrl.isBlank()) {
                cleaned = cleaned.replace(discordWebhookUrl, "[REDACTED_WEBHOOK_URL]");
            }
            msg = msg + ": " + cleaned;
        }
        return msg.length() > 500 ? msg.substring(0, 500) : msg;
    }
}
