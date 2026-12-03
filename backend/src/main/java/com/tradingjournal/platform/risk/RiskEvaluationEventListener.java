package com.tradingjournal.platform.risk;

import com.tradingjournal.platform.trade.TradesNormalizedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class RiskEvaluationEventListener {

    private final RiskRuleEngineService riskRuleEngineService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onTradesNormalized(TradesNormalizedEvent event) {
        try {
            riskRuleEngineService.evaluateAccountRules(event.tradingAccountId());
        } catch (Exception ex) {
            log.error(
                "Post-commit risk rule evaluation failed for account {} (trades remain committed)",
                event.tradingAccountId(),
                ex
            );
        }
    }
}
