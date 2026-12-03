package com.tradingjournal.platform.mt5;

import com.tradingjournal.platform.account.TradingAccount;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;

/**
 * Resolves the effective pre-ledger starting balance so that an MT5_SYNC account whose user
 * entered an initial balance matching the earliest MT5 initial-deposit BALANCE deal does not
 * double-count the starting deposit across analytics and daily-loss percentage rules.
 */
@Component
@RequiredArgsConstructor
public class AccountBaselineResolver {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

    private final Mt5DealRepository mt5DealRepository;

    public BigDecimal resolveStartingBalance(TradingAccount account, List<Mt5Deal> balanceDealsChronological) {
        BigDecimal configuredInitial = account.getInitialBalance().setScale(4, RoundingMode.HALF_UP);
        if (account.getSourceType() != TradingAccount.SourceType.MT5_SYNC
            || configuredInitial.compareTo(BigDecimal.ZERO) <= 0
            || balanceDealsChronological.isEmpty()) {
            return configuredInitial;
        }

        Mt5Deal firstBalance = balanceDealsChronological.get(0);
        Instant earliestTradingTime = mt5DealRepository.findEarliestTradingDealTimeUtc(account.getId()).orElse(null);
        boolean beforeOrAtFirstTrade = earliestTradingTime == null
            || !firstBalance.getDealTimeUtc().isAfter(earliestTradingTime);

        if (beforeOrAtFirstTrade && firstBalance.getProfit().compareTo(configuredInitial) == 0) {
            return ZERO;
        }
        return configuredInitial;
    }
}
