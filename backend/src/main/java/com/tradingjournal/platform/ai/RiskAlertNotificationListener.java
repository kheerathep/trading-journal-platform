package com.tradingjournal.platform.ai;

import com.tradingjournal.platform.risk.RiskAlertCreatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Runs strictly AFTER the RiskAlert row is committed so digest generation and async Discord
 * webhook dispatch never roll back or block alert persistence.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RiskAlertNotificationListener {

    private final RiskDigestAgentService riskDigestAgentService;
    private final WebhookNotifierService webhookNotifierService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onRiskAlertCreated(RiskAlertCreatedEvent event) {
        try {
            riskDigestAgentService.enrichAlertDigest(event.alertId());
        } catch (Exception ex) {
            log.error("Digest enrichment failed for alert {} (alert remains committed)", event.alertId(), ex);
        }

        try {
            webhookNotifierService.dispatchAlertWebhook(event.alertId());
        } catch (Exception ex) {
            log.error("Failed to dispatch webhook for alert {} (alert remains committed)", event.alertId(), ex);
        }
    }
}
