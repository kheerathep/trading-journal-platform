package com.tradingjournal.platform.mt5.dto;

import java.util.List;

public record SyncBatchResponse(
    int insertedCount,
    int duplicateCount,
    int rejectedCount,
    List<DealValidationError> validationErrors,
    SyncCursorDto nextCursor
) {
}
