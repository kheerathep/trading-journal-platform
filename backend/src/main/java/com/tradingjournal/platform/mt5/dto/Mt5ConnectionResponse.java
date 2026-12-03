package com.tradingjournal.platform.mt5.dto;

import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.mt5.Mt5Integration;

import java.math.BigInteger;
import java.time.Instant;

public record Mt5ConnectionResponse(
    String id,
    String tradingAccountId,
    String accountName,
    String mt5Server,
    String mt5LoginMasked,
    TradingAccount.AccountMode accountMode,
    String tokenPrefix,
    Mt5Integration.ConnectionStatus connectionStatus,
    int initialImportDays,
    Long lastSyncedDealTimeMsc,
    BigInteger lastSyncedDealTicket,
    Instant lastHeartbeatAtUtc,
    Instant lastSuccessfulSyncAtUtc,
    Integer lastServerUtcOffsetSec,
    String eaVersion,
    String lastErrorCode,
    String lastErrorMessage,
    Instant tokenRevokedAtUtc,
    Instant createdAt,
    Instant updatedAt
) {
    public static Mt5ConnectionResponse from(Mt5Integration integration) {
        TradingAccount account = integration.getTradingAccount();
        return new Mt5ConnectionResponse(
            integration.getId(),
            account.getId(),
            account.getAccountName(),
            account.getMt5Server(),
            account.getMt5LoginMasked(),
            account.getAccountMode(),
            integration.getTokenPrefix(),
            integration.getConnectionStatus(),
            integration.getInitialImportDays(),
            integration.getLastSyncedDealTimeMsc(),
            integration.getLastSyncedDealTicket(),
            integration.getLastHeartbeatAtUtc(),
            integration.getLastSuccessfulSyncAtUtc(),
            integration.getLastServerUtcOffsetSec(),
            integration.getEaVersion(),
            integration.getLastErrorCode(),
            integration.getLastErrorMessage(),
            integration.getTokenRevokedAtUtc(),
            integration.getCreatedAt(),
            integration.getUpdatedAt()
        );
    }
}
