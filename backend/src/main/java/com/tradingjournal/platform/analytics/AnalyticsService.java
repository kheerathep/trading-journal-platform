package com.tradingjournal.platform.analytics;

import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.analytics.dto.AccountAnalyticsSummaryResponse;
import com.tradingjournal.platform.analytics.dto.DailyCalendarPnlResponse;
import com.tradingjournal.platform.analytics.dto.EquityCurveResponse;
import com.tradingjournal.platform.analytics.dto.EquityPointResponse;
import com.tradingjournal.platform.analytics.dto.MonthlyCalendarPnlResponse;
import com.tradingjournal.platform.common.exception.BusinessException;
import com.tradingjournal.platform.mt5.AccountBaselineResolver;
import com.tradingjournal.platform.mt5.Mt5Deal;
import com.tradingjournal.platform.mt5.Mt5DealRepository;
import com.tradingjournal.platform.trade.Trade;
import com.tradingjournal.platform.trade.TradeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Service
@RequiredArgsConstructor
public class AnalyticsService {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final TradingAccountRepository tradingAccountRepository;
    private final TradeRepository tradeRepository;
    private final Mt5DealRepository mt5DealRepository;
    private final AccountBaselineResolver accountBaselineResolver;

    @Transactional(readOnly = true)
    public AccountAnalyticsSummaryResponse getAccountSummary(
        String accountId,
        String userId,
        Instant fromUtc,
        Instant toUtc
    ) {
        TradingAccount account = tradingAccountRepository.findByIdAndUserId(accountId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));
        return computeSummaryInternal(account, fromUtc, toUtc);
    }

    /**
     * Internal server-bound variant for TradingDataTools / DigestGenerator (accountId already verified server-side).
     */
    @Transactional(readOnly = true)
    public AccountAnalyticsSummaryResponse getAccountSummaryInternal(
        String accountId,
        Instant fromUtc,
        Instant toUtc
    ) {
        TradingAccount account = tradingAccountRepository.findById(accountId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));
        return computeSummaryInternal(account, fromUtc, toUtc);
    }

    @Transactional(readOnly = true)
    public EquityCurveResponse getEquityCurve(
        String accountId,
        String userId,
        Instant fromUtc,
        Instant toUtc
    ) {
        TradingAccount account = tradingAccountRepository.findByIdAndUserId(accountId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));

        List<Trade> closedTrades = tradeRepository.findAllByTradingAccountIdAndStatusOrderByClosedAtUtcAscIdAsc(
            account.getId(), Trade.Status.CLOSED
        );
        List<Mt5Deal> balanceDeals = mt5DealRepository.findAllByTradingAccountIdAndDealTypeOrderByDealTimeUtcAscExternalDealTicketAsc(
            account.getId(), Mt5Deal.DealType.BALANCE
        );

        CurveComputation computed = buildEquityCurve(account, closedTrades, balanceDeals, fromUtc, toUtc);
        return new EquityCurveResponse(
            account.getId(),
            computed.startingBalance(),
            computed.latestEquity(),
            computed.maxDrawdownPct(),
            computed.totalNetCashFlow(),
            computed.points()
        );
    }

    @Transactional(readOnly = true)
    public MonthlyCalendarPnlResponse getMonthlyCalendar(
        String accountId,
        String userId,
        Integer year,
        Integer month
    ) {
        TradingAccount account = tradingAccountRepository.findByIdAndUserId(accountId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));

        ZoneId accountZone = ZoneId.of(account.getTimezone());
        YearMonth currentLocalYm = YearMonth.now(accountZone);
        int resolvedYear = year != null ? year : currentLocalYm.getYear();
        int resolvedMonth = month != null ? month : currentLocalYm.getMonthValue();

        if (resolvedYear < 2000 || resolvedYear > 2100 || resolvedMonth < 1 || resolvedMonth > 12) {
            throw BusinessException.badRequest(
                "INVALID_CALENDAR_PERIOD",
                "Calendar year must be between 2000 and 2100 and month between 1 and 12"
            );
        }

        YearMonth targetYm = YearMonth.of(resolvedYear, resolvedMonth);
        Instant monthStartUtc = targetYm.atDay(1).atStartOfDay(accountZone).toInstant();
        Instant monthEndExclusiveUtc = targetYm.plusMonths(1).atDay(1).atStartOfDay(accountZone).toInstant();

        List<Trade> closedTrades = tradeRepository.findAllByTradingAccountIdAndStatusOrderByClosedAtUtcAscIdAsc(
            account.getId(), Trade.Status.CLOSED
        );

        Map<LocalDate, DayAccumulator> dailyMap = new TreeMap<>();
        for (Trade trade : closedTrades) {
            Instant closedAt = trade.getClosedAtUtc();
            if (closedAt == null || closedAt.isBefore(monthStartUtc) || !closedAt.isBefore(monthEndExclusiveUtc)) {
                continue;
            }
            LocalDate localDate = closedAt.atZone(accountZone).toLocalDate();
            DayAccumulator acc = dailyMap.computeIfAbsent(localDate, d -> new DayAccumulator());
            acc.add(trade.getRealizedNetPnl().setScale(4, RoundingMode.HALF_UP));
        }

        BigDecimal monthlyNetPnl = ZERO;
        int totalClosedTrades = 0;
        int winningDays = 0;
        int losingDays = 0;
        int breakevenDays = 0;
        BigDecimal bestDayPnl = null;
        BigDecimal worstDayPnl = null;
        List<DailyCalendarPnlResponse> days = new ArrayList<>(dailyMap.size());

        for (Map.Entry<LocalDate, DayAccumulator> entry : dailyMap.entrySet()) {
            LocalDate day = entry.getKey();
            DayAccumulator acc = entry.getValue();
            BigDecimal dayNet = acc.netPnl.setScale(4, RoundingMode.HALF_UP);

            monthlyNetPnl = monthlyNetPnl.add(dayNet).setScale(4, RoundingMode.HALF_UP);
            totalClosedTrades += acc.tradeCount;

            int cmp = dayNet.compareTo(BigDecimal.ZERO);
            if (cmp > 0) {
                winningDays++;
            } else if (cmp < 0) {
                losingDays++;
            } else {
                breakevenDays++;
            }

            if (bestDayPnl == null || dayNet.compareTo(bestDayPnl) > 0) {
                bestDayPnl = dayNet;
            }
            if (worstDayPnl == null || dayNet.compareTo(worstDayPnl) < 0) {
                worstDayPnl = dayNet;
            }

            BigDecimal winRatePct = acc.tradeCount == 0
                ? ZERO
                : BigDecimal.valueOf(acc.winningTrades)
                    .multiply(HUNDRED)
                    .divide(BigDecimal.valueOf(acc.tradeCount), 4, RoundingMode.HALF_UP);

            Instant dayStartUtc = day.atStartOfDay(accountZone).toInstant();
            Instant dayEndUtc = day.plusDays(1).atStartOfDay(accountZone).toInstant().minusMillis(1);

            days.add(new DailyCalendarPnlResponse(
                day,
                dayStartUtc,
                dayEndUtc,
                dayNet,
                acc.grossProfit.setScale(4, RoundingMode.HALF_UP),
                acc.grossLossAbs.setScale(4, RoundingMode.HALF_UP),
                acc.tradeCount,
                acc.winningTrades,
                acc.losingTrades,
                acc.breakevenTrades,
                winRatePct
            ));
        }

        return new MonthlyCalendarPnlResponse(
            account.getId(),
            resolvedYear,
            resolvedMonth,
            account.getTimezone(),
            account.getCurrency(),
            monthlyNetPnl,
            totalClosedTrades,
            days.size(),
            winningDays,
            losingDays,
            breakevenDays,
            bestDayPnl,
            worstDayPnl,
            days
        );
    }

    private AccountAnalyticsSummaryResponse computeSummaryInternal(
        TradingAccount account,
        Instant fromUtc,
        Instant toUtc
    ) {
        List<Trade> allClosed = tradeRepository.findAllByTradingAccountIdAndStatusOrderByClosedAtUtcAscIdAsc(
            account.getId(), Trade.Status.CLOSED
        );
        List<Mt5Deal> allBalanceDeals = mt5DealRepository.findAllByTradingAccountIdAndDealTypeOrderByDealTimeUtcAscExternalDealTicketAsc(
            account.getId(), Mt5Deal.DealType.BALANCE
        );

        List<Trade> filteredClosed = allClosed.stream()
            .filter(t -> isWithinRange(t.getClosedAtUtc(), fromUtc, toUtc))
            .toList();

        int winning = 0;
        int losing = 0;
        int breakeven = 0;
        BigDecimal netPnl = ZERO;
        BigDecimal grossProfit = ZERO;
        BigDecimal grossLossAbs = ZERO;

        for (Trade t : filteredClosed) {
            BigDecimal pnl = t.getRealizedNetPnl().setScale(4, RoundingMode.HALF_UP);
            netPnl = netPnl.add(pnl);
            int cmp = pnl.compareTo(BigDecimal.ZERO);
            if (cmp > 0) {
                winning++;
                grossProfit = grossProfit.add(pnl);
            } else if (cmp < 0) {
                losing++;
                grossLossAbs = grossLossAbs.add(pnl.abs());
            } else {
                breakeven++;
            }
        }

        int totalClosed = filteredClosed.size();
        BigDecimal winRatePct = totalClosed == 0
            ? ZERO
            : BigDecimal.valueOf(winning)
                .multiply(HUNDRED)
                .divide(BigDecimal.valueOf(totalClosed), 4, RoundingMode.HALF_UP);

        BigDecimal profitFactor = grossLossAbs.compareTo(BigDecimal.ZERO) > 0
            ? grossProfit.divide(grossLossAbs, 4, RoundingMode.HALF_UP)
            : null;

        BigDecimal avgWin = winning == 0
            ? ZERO
            : grossProfit.divide(BigDecimal.valueOf(winning), 4, RoundingMode.HALF_UP);

        BigDecimal avgLossAbs = losing == 0
            ? ZERO
            : grossLossAbs.divide(BigDecimal.valueOf(losing), 4, RoundingMode.HALF_UP);

        BigDecimal expectancy = totalClosed == 0
            ? ZERO
            : netPnl.divide(BigDecimal.valueOf(totalClosed), 4, RoundingMode.HALF_UP);

        int openCount = Math.toIntExact(
            tradeRepository.countByTradingAccountIdAndStatus(account.getId(), Trade.Status.OPEN)
                + tradeRepository.countByTradingAccountIdAndStatus(account.getId(), Trade.Status.PARTIALLY_CLOSED)
        );
        int incompleteCount = Math.toIntExact(
            tradeRepository.countByTradingAccountIdAndStatus(account.getId(), Trade.Status.INCOMPLETE)
        );

        CurveComputation curve = buildEquityCurve(account, allClosed, allBalanceDeals, fromUtc, toUtc);

        return new AccountAnalyticsSummaryResponse(
            account.getId(),
            fromUtc,
            toUtc,
            totalClosed,
            winning,
            losing,
            breakeven,
            openCount,
            incompleteCount,
            winRatePct,
            profitFactor,
            expectancy,
            netPnl.setScale(4, RoundingMode.HALF_UP),
            grossProfit.setScale(4, RoundingMode.HALF_UP),
            grossLossAbs.setScale(4, RoundingMode.HALF_UP),
            avgWin,
            avgLossAbs,
            curve.maxDrawdownPct(),
            curve.latestEquity(),
            curve.totalNetCashFlow()
        );
    }

    private CurveComputation buildEquityCurve(
        TradingAccount account,
        List<Trade> closedTrades,
        List<Mt5Deal> balanceDeals,
        Instant fromUtc,
        Instant toUtc
    ) {
        List<LedgerEvent> events = new ArrayList<>(closedTrades.size() + balanceDeals.size());
        for (Trade t : closedTrades) {
            Instant ts = t.getClosedAtUtc() != null ? t.getClosedAtUtc() : t.getUpdatedAt();
            events.add(new LedgerEvent(ts, "TRADE", t.getId(), t.getRealizedNetPnl().setScale(4, RoundingMode.HALF_UP)));
        }
        for (Mt5Deal d : balanceDeals) {
            events.add(new LedgerEvent(d.getDealTimeUtc(), "CASH_FLOW", d.getId(), d.getProfit().setScale(4, RoundingMode.HALF_UP)));
        }

        events.sort(Comparator.comparing(LedgerEvent::timestampUtc)
            .thenComparing(e -> "CASH_FLOW".equals(e.eventType()) ? 0 : 1)
            .thenComparing(LedgerEvent::referenceId));

        BigDecimal startingBalance = accountBaselineResolver.resolveStartingBalance(account, balanceDeals);
        BigDecimal runningEquity = startingBalance;
        BigDecimal peakEquity = runningEquity;
        BigDecimal maxDrawdownPct = ZERO;
        BigDecimal totalNetCashFlow = ZERO;
        List<EquityPointResponse> points = new ArrayList<>();

        for (LedgerEvent event : events) {
            boolean inRange = isWithinRange(event.timestampUtc(), fromUtc, toUtc);
            runningEquity = runningEquity.add(event.deltaAmount()).setScale(4, RoundingMode.HALF_UP);

            if ("CASH_FLOW".equals(event.eventType())) {
                // Adjust peak by the exact external cash flow so deposits/withdrawals never distort trading drawdown %.
                peakEquity = peakEquity.add(event.deltaAmount()).setScale(4, RoundingMode.HALF_UP);
                if (peakEquity.compareTo(runningEquity) < 0) {
                    peakEquity = runningEquity;
                }
                if (inRange) {
                    totalNetCashFlow = totalNetCashFlow.add(event.deltaAmount()).setScale(4, RoundingMode.HALF_UP);
                }
            } else {
                if (runningEquity.compareTo(peakEquity) > 0) {
                    peakEquity = runningEquity;
                }
            }

            BigDecimal ddAmt = peakEquity.subtract(runningEquity).setScale(4, RoundingMode.HALF_UP);
            if (ddAmt.compareTo(BigDecimal.ZERO) < 0) {
                ddAmt = ZERO;
            }
            BigDecimal ddPct = peakEquity.compareTo(BigDecimal.ZERO) > 0
                ? ddAmt.multiply(HUNDRED).divide(peakEquity, 4, RoundingMode.HALF_UP)
                : ZERO;

            if (inRange) {
                if ("TRADE".equals(event.eventType()) && ddPct.compareTo(maxDrawdownPct) > 0) {
                    maxDrawdownPct = ddPct;
                }
                points.add(new EquityPointResponse(
                    event.timestampUtc(),
                    event.eventType(),
                    event.referenceId(),
                    event.deltaAmount(),
                    runningEquity,
                    ddAmt,
                    ddPct
                ));
            }
        }

        return new CurveComputation(startingBalance, points, runningEquity, maxDrawdownPct, totalNetCashFlow);
    }

    private boolean isWithinRange(Instant ts, Instant fromUtc, Instant toUtc) {
        if (ts == null) {
            return false;
        }
        if (fromUtc != null && ts.isBefore(fromUtc)) {
            return false;
        }
        return toUtc == null || !ts.isAfter(toUtc);
    }

    private record LedgerEvent(Instant timestampUtc, String eventType, String referenceId, BigDecimal deltaAmount) {
    }

    private record CurveComputation(
        BigDecimal startingBalance,
        List<EquityPointResponse> points,
        BigDecimal latestEquity,
        BigDecimal maxDrawdownPct,
        BigDecimal totalNetCashFlow
    ) {
    }

    private static final class DayAccumulator {
        private BigDecimal netPnl = ZERO;
        private BigDecimal grossProfit = ZERO;
        private BigDecimal grossLossAbs = ZERO;
        private int tradeCount = 0;
        private int winningTrades = 0;
        private int losingTrades = 0;
        private int breakevenTrades = 0;

        void add(BigDecimal pnl) {
            tradeCount++;
            netPnl = netPnl.add(pnl);
            int cmp = pnl.compareTo(BigDecimal.ZERO);
            if (cmp > 0) {
                winningTrades++;
                grossProfit = grossProfit.add(pnl);
            } else if (cmp < 0) {
                losingTrades++;
                grossLossAbs = grossLossAbs.add(pnl.abs());
            } else {
                breakevenTrades++;
            }
        }
    }
}
