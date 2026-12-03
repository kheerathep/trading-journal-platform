package com.tradingjournal.platform.ai;

import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.common.exception.BusinessException;
import com.tradingjournal.platform.risk.RiskAlert;
import com.tradingjournal.platform.risk.RiskAlertRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;

@Slf4j
@Service
public class RiskDigestAgentService {

    private final List<DigestGenerator> generators;
    private final TemplateDigestGenerator templateFallback;
    private final RiskAlertRepository riskAlertRepository;
    private final TradingAccountRepository tradingAccountRepository;
    private final String configuredMode;

    public RiskDigestAgentService(
        List<DigestGenerator> generators,
        TemplateDigestGenerator templateFallback,
        RiskAlertRepository riskAlertRepository,
        TradingAccountRepository tradingAccountRepository,
        @Value("${app.ai.digest:template}") String configuredMode
    ) {
        this.generators = generators;
        this.templateFallback = templateFallback;
        this.riskAlertRepository = riskAlertRepository;
        this.tradingAccountRepository = tradingAccountRepository;
        this.configuredMode = configuredMode != null ? configuredMode.trim().toLowerCase(Locale.ROOT) : "template";
    }

    /**
     * Enriches a committed RiskAlert with ai_summary in its own transaction.
     * Falls back to TemplateDigestGenerator if the primary generator throws.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public String enrichAlertDigest(String alertId) {
        RiskAlert alert = riskAlertRepository.findByIdWithAccountAndRule(alertId).orElse(null);
        if (alert == null) {
            return null;
        }

        String accountId = alert.getTradingAccount().getId();
        String summary;
        DigestGenerator primary = resolvePrimaryGenerator();
        try {
            summary = primary.generateAlertDigest(accountId, alert);
        } catch (Exception ex) {
            log.warn("Primary digest generator (mode={}) failed for alert {}; falling back to template",
                primary.mode(), alertId, ex);
            summary = templateFallback.generateAlertDigest(accountId, alert);
        }

        alert.setAiSummary(summary);
        riskAlertRepository.saveAndFlush(alert);
        return summary;
    }

    @Transactional(readOnly = true)
    public DigestResponse generateAccountDigest(String accountId, String userId) {
        tradingAccountRepository.findByIdAndUserId(accountId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));

        DigestGenerator primary = resolvePrimaryGenerator();
        try {
            return new DigestResponse(accountId, primary.mode(), primary.generateAccountDigest(accountId));
        } catch (Exception ex) {
            log.warn("Primary digest generator failed for account {}; falling back to template", accountId, ex);
            return new DigestResponse(accountId, templateFallback.mode(), templateFallback.generateAccountDigest(accountId));
        }
    }

    @Transactional(readOnly = true)
    public DigestResponse askAnalyst(String accountId, String userId, String question) {
        tradingAccountRepository.findByIdAndUserId(accountId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));

        DigestGenerator primary = resolvePrimaryGenerator();
        try {
            return new DigestResponse(accountId, primary.mode(), primary.answerQuestion(accountId, question));
        } catch (Exception ex) {
            log.warn("Primary AI analyst failed for account {}; falling back to template", accountId, ex);
            return new DigestResponse(accountId, templateFallback.mode(), templateFallback.answerQuestion(accountId, question));
        }
    }

    private DigestGenerator resolvePrimaryGenerator() {
        return generators.stream()
            .filter(g -> g.mode().equalsIgnoreCase(configuredMode))
            .findFirst()
            .orElse(templateFallback);
    }

    public record DigestResponse(
        String tradingAccountId,
        String mode,
        String content
    ) {
    }
}
