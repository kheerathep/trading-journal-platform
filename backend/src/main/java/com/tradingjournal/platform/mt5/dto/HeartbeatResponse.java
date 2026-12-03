package com.tradingjournal.platform.mt5.dto;

import com.tradingjournal.platform.account.TradingAccount;

import java.time.Instant;

public record HeartbeatResponse(
    String status,
    Instant serverTimeUtc,
    String tradingAccountId,
    TradingAccount.AccountMode accountMode,
    int initialImportDays,
    SyncCursorDto nextCursor
) {
}
