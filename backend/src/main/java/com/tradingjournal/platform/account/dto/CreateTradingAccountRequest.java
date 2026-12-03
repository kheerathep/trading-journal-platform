package com.tradingjournal.platform.account.dto;

import com.tradingjournal.platform.account.TradingAccount;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record CreateTradingAccountRequest(
    @NotBlank(message = "Account name is required")
    @Size(max = 100, message = "Account name must not exceed 100 characters")
    String accountName,

    @Size(max = 100, message = "Broker name must not exceed 100 characters")
    String brokerName,

    @Size(max = 100, message = "MT5 server must not exceed 100 characters")
    String mt5Server,

    @Size(max = 64, message = "MT5 login must not exceed 64 characters")
    @Pattern(regexp = "^$|^[0-9]{1,32}$", message = "MT5 login must contain digits only")
    String mt5Login,

    TradingAccount.AccountType accountType,

    TradingAccount.SourceType sourceType,

    @Pattern(regexp = "^[A-Za-z]{3}$", message = "Currency must be a 3-letter ISO code")
    String currency,

    @Size(max = 64, message = "Timezone must not exceed 64 characters")
    String timezone,

    @DecimalMin(value = "0.0000", message = "Initial balance must be non-negative")
    BigDecimal initialBalance
) {
}
