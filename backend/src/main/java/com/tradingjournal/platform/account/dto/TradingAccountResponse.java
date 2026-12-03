package com.tradingjournal.platform.account.dto;

import com.tradingjournal.platform.account.TradingAccount;

import java.math.BigDecimal;
import java.time.Instant;

public record TradingAccountResponse(
    String id,
    String accountName,
    String brokerName,
    String mt5Server,
    String mt5LoginMasked,
    TradingAccount.AccountType accountType,
    TradingAccount.SourceType sourceType,
    TradingAccount.AccountMode accountMode,
    String currency,
    String timezone,
    BigDecimal initialBalance,
    BigDecimal currentBalance,
    BigDecimal currentEquity,
    TradingAccount.AccountStatus accountStatus,
    Instant createdAt,
    Instant updatedAt
) {
    public static TradingAccountResponse from(TradingAccount account) {
        return new TradingAccountResponse(
            account.getId(),
            account.getAccountName(),
            account.getBrokerName(),
            account.getMt5Server(),
            account.getMt5LoginMasked(),
            account.getAccountType(),
            account.getSourceType(),
            account.getAccountMode(),
            account.getCurrency(),
            account.getTimezone(),
            account.getInitialBalance(),
            account.getCurrentBalance(),
            account.getCurrentEquity(),
            account.getAccountStatus(),
            account.getCreatedAt(),
            account.getUpdatedAt()
        );
    }
}
