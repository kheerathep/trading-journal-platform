package com.tradingjournal.platform.trade;

import com.tradingjournal.platform.mt5.DealsIngestedEvent;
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
public class TradeNormalizationEventListener {

    private final TradeNormalizationService tradeNormalizationService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onDealsIngested(DealsIngestedEvent event) {
        try {
            tradeNormalizationService.normalizePositions(
                event.tradingAccountId(),
                event.affectedPositionIds()
            );
        } catch (Exception ex) {
            log.error(
                "Post-commit trade normalization failed for account {} (sync response unaffected)",
                event.tradingAccountId(),
                ex
            );
        }
    }
}
