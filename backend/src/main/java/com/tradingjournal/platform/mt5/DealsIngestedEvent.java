package com.tradingjournal.platform.mt5;

import java.math.BigInteger;
import java.util.Set;

/**
 * Published inside the sync ingestion transaction and consumed by AFTER_COMMIT listeners (Phase 4).
 */
public record DealsIngestedEvent(
    String tradingAccountId,
    String integrationId,
    Set<BigInteger> affectedPositionIds,
    int insertedCount
) {
}
