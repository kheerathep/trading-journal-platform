package com.tradingjournal.platform.intelligence;

import com.tradingjournal.platform.trade.TradeJournalUpdatedEvent;
import com.tradingjournal.platform.trade.TradesNormalizedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Slf4j
@Component
@RequiredArgsConstructor
public class GoldMartRefreshEventListener {

    private final GoldMartService goldMartService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onTradesNormalized(TradesNormalizedEvent event) {
        try {
            goldMartService.rebuildDailyMartAndSnapshot(event.tradingAccountId());
        } catch (Exception ex) {
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            }
            log.error(
                "Post-commit gold mart refresh failed after trade normalization for account {} (trades remain committed)",
                event.tradingAccountId(),
                ex
            );
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onTradeJournalUpdated(TradeJournalUpdatedEvent event) {
        try {
            goldMartService.rebuildDailyMartAndSnapshot(event.tradingAccountId());
        } catch (Exception ex) {
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            }
            log.error(
                "Post-commit gold mart refresh failed after journal update for account {} trade {} (journal update remains committed)",
                event.tradingAccountId(),
                event.tradeId(),
                ex
            );
        }
    }
}
