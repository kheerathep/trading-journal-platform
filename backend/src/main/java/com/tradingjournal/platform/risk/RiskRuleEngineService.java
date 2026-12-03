package com.tradingjournal.platform.risk;

import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.common.exception.BusinessException;
import com.tradingjournal.platform.mt5.AccountBaselineResolver;
import com.tradingjournal.platform.mt5.Mt5Deal;
import com.tradingjournal.platform.mt5.Mt5DealRepository;
import com.tradingjournal.platform.risk.dto.AccountRiskStatusResponse;
import com.tradingjournal.platform.risk.dto.CreateRiskRuleRequest;
import com.tradingjournal.platform.risk.dto.RiskAlertResponse;
import com.tradingjournal.platform.risk.dto.RiskRuleProgressResponse;
import com.tradingjournal.platform.risk.dto.RiskRuleResponse;
import com.tradingjournal.platform.risk.dto.UpdateRiskRuleRequest;
import com.tradingjournal.platform.trade.Trade;
import com.tradingjournal.platform.trade.TradeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class RiskRuleEngineService {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final Set<String> ALLOWED_CHANNEL_NAMES = Set.of("DISCORD", "IN_APP");

    private final TradingAccountRepository tradingAccountRepository;
    private final RiskRuleRepository riskRuleRepository;
    private final RiskAlertRepository riskAlertRepository;
    private final TradeRepository tradeRepository;
    private final Mt5DealRepository mt5DealRepository;
    private final AccountBaselineResolver accountBaselineResolver;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * Evaluates active MVP risk rules (MAX_DAILY_LOSS_AMT, MAX_DAILY_LOSS_PCT, MAX_CONSECUTIVE_LOSSES),
     * saves any new RiskAlert rows first inside this transaction, and publishes RiskAlertCreatedEvent
     * for AFTER_COMMIT digest + async webhook dispatch.
     */
    @Transactional
    public List<RiskAlert> evaluateAccountRules(String tradingAccountId) {
        TradingAccount account = tradingAccountRepository.findById(tradingAccountId).orElse(null);
        if (account == null || account.getAccountStatus() != TradingAccount.AccountStatus.ACTIVE) {
            return List.of();
        }

        List<RiskRule> activeRules = riskRuleRepository.findAllByTradingAccountIdAndActiveTrueOrderByCreatedAtAsc(account.getId());
        if (activeRules.isEmpty()) {
            return List.of();
        }

        List<Trade> closedTrades = tradeRepository.findAllByTradingAccountIdAndStatusOrderByClosedAtUtcAscIdAsc(
            account.getId(), Trade.Status.CLOSED
        );
        if (closedTrades.isEmpty()) {
            return List.of();
        }

        ZoneId accountZone = ZoneId.of(account.getTimezone());
        Trade latestClosedTrade = closedTrades.get(closedTrades.size() - 1);
        Instant referenceInstant = latestClosedTrade.getClosedAtUtc() != null
            ? latestClosedTrade.getClosedAtUtc()
            : Instant.now();
        LocalDate targetLocalDate = referenceInstant.atZone(accountZone).toLocalDate();

        Instant dayStartUtc = targetLocalDate.atStartOfDay(accountZone).toInstant();
        Instant dayEndUtc = targetLocalDate.plusDays(1).atStartOfDay(accountZone).toInstant();

        BigDecimal dailyNetPnl = ZERO;
        for (Trade trade : closedTrades) {
            Instant closedAt = trade.getClosedAtUtc();
            if (closedAt != null && !closedAt.isBefore(dayStartUtc) && closedAt.isBefore(dayEndUtc)) {
                dailyNetPnl = dailyNetPnl.add(trade.getRealizedNetPnl()).setScale(4, RoundingMode.HALF_UP);
            }
        }
        BigDecimal dailyLossAmt = dailyNetPnl.compareTo(BigDecimal.ZERO) < 0
            ? dailyNetPnl.abs().setScale(4, RoundingMode.HALF_UP)
            : ZERO;

        BigDecimal startOfDayBalance = null;
        StreakInfo streak = computeCurrentLosingStreak(closedTrades);

        List<RiskAlert> createdAlerts = new java.util.ArrayList<>();

        for (RiskRule rule : activeRules) {
            switch (rule.getRuleType()) {
                case MAX_DAILY_LOSS_AMT -> {
                    String periodKey = "DAILY:" + targetLocalDate;
                    evaluateThresholdAndCreateAlert(
                        account,
                        rule,
                        dailyLossAmt,
                        periodKey,
                        String.format("Daily loss %s %s reached threshold %s %s (%s)",
                            dailyLossAmt.toPlainString(), account.getCurrency(),
                            rule.getThresholdValue().toPlainString(), account.getCurrency(),
                            targetLocalDate)
                    ).ifPresent(createdAlerts::add);
                }
                case MAX_DAILY_LOSS_PCT -> {
                    if (startOfDayBalance == null) {
                        startOfDayBalance = computeStartOfDayBalance(account, closedTrades, dayStartUtc, dayEndUtc);
                    }
                    if (startOfDayBalance.compareTo(BigDecimal.ZERO) <= 0) {
                        log.warn("Skipping MAX_DAILY_LOSS_PCT for account {}: non-positive start-of-day balance", account.getId());
                        continue;
                    }
                    BigDecimal dailyLossPct = dailyLossAmt.multiply(HUNDRED)
                        .divide(startOfDayBalance, 4, RoundingMode.HALF_UP);
                    String periodKey = "DAILY:" + targetLocalDate;
                    evaluateThresholdAndCreateAlert(
                        account,
                        rule,
                        dailyLossPct,
                        periodKey,
                        String.format("Daily loss %s%% (start-of-day balance %s %s) reached threshold %s%% (%s)",
                            dailyLossPct.toPlainString(),
                            startOfDayBalance.toPlainString(),
                            account.getCurrency(),
                            rule.getThresholdValue().toPlainString(),
                            targetLocalDate)
                    ).ifPresent(createdAlerts::add);
                }
                case MAX_CONSECUTIVE_LOSSES -> {
                    if (streak.count() > 0 && streak.firstLosingTradeId() != null) {
                        BigDecimal streakVal = BigDecimal.valueOf(streak.count()).setScale(4, RoundingMode.HALF_UP);
                        String periodKey = "STREAK:" + streak.firstLosingTradeId();
                        evaluateThresholdAndCreateAlert(
                            account,
                            rule,
                            streakVal,
                            periodKey,
                            String.format("Consecutive losing streak of %d trades reached limit %s",
                                streak.count(), rule.getThresholdValue().stripTrailingZeros().toPlainString())
                        ).ifPresent(createdAlerts::add);
                    }
                }
                default -> {
                    // Other enum values (MAX_DRAWDOWN_PCT, MAX_POSITION_LOT) remain in the enum but are not evaluated in MVP.
                }
            }
        }

        return createdAlerts;
    }

    @Transactional(readOnly = true)
    public List<RiskRuleResponse> listRules(String accountId, String userId) {
        tradingAccountRepository.findByIdAndUserId(accountId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));
        return riskRuleRepository.findAllByTradingAccountIdOrderByCreatedAtAsc(accountId)
            .stream()
            .map(RiskRuleResponse::from)
            .toList();
    }

    @Transactional(readOnly = true)
    public AccountRiskStatusResponse getAccountRiskStatus(String accountId, String userId) {
        TradingAccount account = tradingAccountRepository.findByIdAndUserId(accountId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));

        List<RiskRule> rules = riskRuleRepository.findAllByTradingAccountIdOrderByCreatedAtAsc(account.getId());
        List<Trade> closedTrades = tradeRepository.findAllByTradingAccountIdAndStatusOrderByClosedAtUtcAscIdAsc(
            account.getId(), Trade.Status.CLOSED
        );

        ZoneId accountZone = ZoneId.of(account.getTimezone());
        LocalDate todayLocal = LocalDate.now(accountZone);
        Instant dayStartUtc = todayLocal.atStartOfDay(accountZone).toInstant();
        Instant dayEndUtc = todayLocal.plusDays(1).atStartOfDay(accountZone).toInstant();

        BigDecimal todayRealizedNetPnl = ZERO;
        int todayClosedTrades = 0;
        for (Trade trade : closedTrades) {
            Instant closedAt = trade.getClosedAtUtc();
            if (closedAt != null && !closedAt.isBefore(dayStartUtc) && closedAt.isBefore(dayEndUtc)) {
                todayRealizedNetPnl = todayRealizedNetPnl.add(trade.getRealizedNetPnl()).setScale(4, RoundingMode.HALF_UP);
                todayClosedTrades++;
            }
        }

        BigDecimal todayDailyLossAmt = todayRealizedNetPnl.compareTo(BigDecimal.ZERO) < 0
            ? todayRealizedNetPnl.abs().setScale(4, RoundingMode.HALF_UP)
            : ZERO;

        BigDecimal startOfDayBalance = computeStartOfDayBalance(account, closedTrades, dayStartUtc, dayEndUtc);
        BigDecimal todayDailyLossPct = startOfDayBalance.compareTo(BigDecimal.ZERO) > 0
            ? todayDailyLossAmt.multiply(HUNDRED).divide(startOfDayBalance, 4, RoundingMode.HALF_UP)
            : ZERO;

        StreakInfo streak = computeCurrentLosingStreak(closedTrades);
        BigDecimal streakVal = BigDecimal.valueOf(streak.count()).setScale(4, RoundingMode.HALF_UP);

        List<RiskRuleProgressResponse> ruleProgress = new java.util.ArrayList<>(rules.size());
        for (RiskRule rule : rules) {
            BigDecimal threshold = rule.getThresholdValue().setScale(4, RoundingMode.HALF_UP);
            BigDecimal used = switch (rule.getRuleType()) {
                case MAX_DAILY_LOSS_AMT -> todayDailyLossAmt;
                case MAX_DAILY_LOSS_PCT -> todayDailyLossPct;
                case MAX_CONSECUTIVE_LOSSES -> streakVal;
                default -> ZERO;
            };

            BigDecimal remaining = threshold.subtract(used).setScale(4, RoundingMode.HALF_UP);
            if (remaining.compareTo(BigDecimal.ZERO) < 0) {
                remaining = ZERO;
            }

            BigDecimal usedPct = threshold.compareTo(BigDecimal.ZERO) > 0
                ? used.multiply(HUNDRED).divide(threshold, 4, RoundingMode.HALF_UP)
                : ZERO;

            String status;
            if (!rule.isActive()) {
                status = "PAUSED";
            } else if (used.compareTo(threshold) >= 0) {
                status = "BREACHED";
            } else if (rule.getWarningRatio() != null
                && rule.getWarningRatio().compareTo(BigDecimal.ZERO) > 0
                && rule.getWarningRatio().compareTo(BigDecimal.ONE) < 0
                && used.compareTo(threshold.multiply(rule.getWarningRatio()).setScale(4, RoundingMode.HALF_UP)) >= 0) {
                status = "WARNING";
            } else {
                status = "SAFE";
            }

            ruleProgress.add(new RiskRuleProgressResponse(
                rule.getId(),
                rule.getRuleType(),
                rule.isActive(),
                threshold,
                rule.getWarningRatio(),
                used,
                remaining,
                usedPct,
                status
            ));
        }

        return new AccountRiskStatusResponse(
            account.getId(),
            account.getTimezone(),
            account.getCurrency(),
            todayLocal,
            startOfDayBalance,
            todayRealizedNetPnl,
            todayDailyLossAmt,
            todayDailyLossPct,
            todayClosedTrades,
            streak.count(),
            ruleProgress
        );
    }

    @Transactional
    public RiskRuleResponse createRule(String accountId, String userId, CreateRiskRuleRequest request) {
        TradingAccount account = tradingAccountRepository.findByIdAndUserId(accountId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));

        if (riskRuleRepository.existsByTradingAccountIdAndRuleType(account.getId(), request.ruleType())) {
            throw BusinessException.conflict(
                "RISK_RULE_ALREADY_EXISTS",
                "A risk rule of type " + request.ruleType() + " already exists for this account"
            );
        }

        String sanitizedChannels = validateAndNormalizeNotifyChannels(request.notifyChannels());

        RiskRule rule = RiskRule.builder()
            .tradingAccount(account)
            .ruleType(request.ruleType())
            .thresholdValue(request.thresholdValue().setScale(4, RoundingMode.HALF_UP))
            .warningRatio(request.warningRatio() != null ? request.warningRatio().setScale(4, RoundingMode.HALF_UP) : null)
            .active(request.active() == null || request.active())
            .notifyChannels(sanitizedChannels)
            .build();

        return RiskRuleResponse.from(riskRuleRepository.save(rule));
    }

    @Transactional
    public RiskRuleResponse updateRule(String ruleId, String userId, UpdateRiskRuleRequest request) {
        RiskRule rule = riskRuleRepository.findByIdAndUserId(ruleId, userId)
            .orElseThrow(() -> BusinessException.notFound("Risk rule not found"));

        if (request.thresholdValue() != null) {
            rule.setThresholdValue(request.thresholdValue().setScale(4, RoundingMode.HALF_UP));
        }
        if (request.warningRatio() != null) {
            rule.setWarningRatio(request.warningRatio().setScale(4, RoundingMode.HALF_UP));
        }
        if (request.active() != null) {
            rule.setActive(request.active());
        }
        if (request.notifyChannels() != null) {
            rule.setNotifyChannels(validateAndNormalizeNotifyChannels(request.notifyChannels()));
        }

        return RiskRuleResponse.from(riskRuleRepository.save(rule));
    }

    @Transactional
    public void deleteRule(String ruleId, String userId) {
        RiskRule rule = riskRuleRepository.findByIdAndUserId(ruleId, userId)
            .orElseThrow(() -> BusinessException.notFound("Risk rule not found"));

        if (riskAlertRepository.existsByRiskRuleId(rule.getId())) {
            throw BusinessException.conflict(
                "RISK_RULE_HAS_ALERTS",
                "Cannot delete a risk rule with historical alerts; deactivate it instead"
            );
        }
        riskRuleRepository.delete(rule);
    }

    @Transactional(readOnly = true)
    public List<RiskAlertResponse> listAlerts(String userId, String accountId, RiskAlert.AlertStatus status) {
        if (accountId != null && !accountId.isBlank()) {
            tradingAccountRepository.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> BusinessException.notFound("Trading account not found"));
        }
        String cleanAccountId = (accountId != null && !accountId.isBlank()) ? accountId.trim() : null;
        return riskAlertRepository.findFilteredByUserId(userId, cleanAccountId, status)
            .stream()
            .map(RiskAlertResponse::from)
            .toList();
    }

    @Transactional
    public RiskAlertResponse acknowledgeAlert(String alertId, String userId) {
        RiskAlert alert = riskAlertRepository.findByIdAndUserId(alertId, userId)
            .orElseThrow(() -> BusinessException.notFound("Risk alert not found"));
        if (alert.getAlertStatus() != RiskAlert.AlertStatus.ACKNOWLEDGED) {
            alert.setAlertStatus(RiskAlert.AlertStatus.ACKNOWLEDGED);
            alert.setAcknowledgedAtUtc(Instant.now());
            alert = riskAlertRepository.save(alert);
        }
        return RiskAlertResponse.from(alert);
    }

    private java.util.Optional<RiskAlert> evaluateThresholdAndCreateAlert(
        TradingAccount account,
        RiskRule rule,
        BigDecimal observedValue,
        String periodKey,
        String details
    ) {
        BigDecimal threshold = rule.getThresholdValue().setScale(4, RoundingMode.HALF_UP);
        RiskAlert.Severity severity = null;
        BigDecimal effectiveThreshold = threshold;

        if (observedValue.compareTo(threshold) >= 0) {
            severity = RiskAlert.Severity.CRITICAL;
        } else if (rule.getWarningRatio() != null
            && rule.getWarningRatio().compareTo(BigDecimal.ZERO) > 0
            && rule.getWarningRatio().compareTo(BigDecimal.ONE) < 0) {
            BigDecimal warningThreshold = threshold.multiply(rule.getWarningRatio()).setScale(4, RoundingMode.HALF_UP);
            if (observedValue.compareTo(warningThreshold) >= 0) {
                severity = RiskAlert.Severity.WARNING;
                effectiveThreshold = warningThreshold;
            }
        }

        if (severity == null) {
            return java.util.Optional.empty();
        }

        String alertType = severity.name();
        // Pre-select check: never catch-and-continue on DataIntegrityViolationException.
        if (riskAlertRepository.existsByRiskRuleIdAndAlertTypeAndPeriodKey(rule.getId(), alertType, periodKey)) {
            return java.util.Optional.empty();
        }

        String title = String.format("[%s] %s on %s", severity.name(), rule.getRuleType().name(), account.getAccountName());

        RiskAlert alert = RiskAlert.builder()
            .tradingAccount(account)
            .riskRule(rule)
            .alertType(alertType)
            .severity(severity)
            .periodKey(periodKey)
            .observedValue(observedValue)
            .thresholdValue(effectiveThreshold)
            .title(title.length() > 200 ? title.substring(0, 200) : title)
            .details(details)
            .alertStatus(RiskAlert.AlertStatus.OPEN)
            .deliveryStatus(RiskAlert.DeliveryStatus.PENDING)
            .deliveryAttempts(0)
            .triggeredAtUtc(Instant.now())
            .build();

        RiskAlert saved = riskAlertRepository.saveAndFlush(alert);
        eventPublisher.publishEvent(new RiskAlertCreatedEvent(
            saved.getId(),
            account.getId(),
            rule.getNotifyChannels()
        ));
        return java.util.Optional.of(saved);
    }

    private BigDecimal computeStartOfDayBalance(
        TradingAccount account,
        List<Trade> closedTrades,
        Instant dayStartUtc,
        Instant dayEndUtc
    ) {
        List<Mt5Deal> balanceDeals = mt5DealRepository.findAllByTradingAccountIdAndDealTypeOrderByDealTimeUtcAscExternalDealTicketAsc(
            account.getId(), Mt5Deal.DealType.BALANCE
        );
        BigDecimal balance = accountBaselineResolver.resolveStartingBalance(account, balanceDeals);

        for (Mt5Deal d : balanceDeals) {
            if (d.getDealTimeUtc().isBefore(dayStartUtc)) {
                balance = balance.add(d.getProfit()).setScale(4, RoundingMode.HALF_UP);
            }
        }

        for (Trade t : closedTrades) {
            if (t.getClosedAtUtc() != null && t.getClosedAtUtc().isBefore(dayStartUtc)) {
                balance = balance.add(t.getRealizedNetPnl()).setScale(4, RoundingMode.HALF_UP);
            }
        }

        // Day-1 initial funding edge case: if pre-day balance is <= 0 because the opening BALANCE
        // deposit (e.g. deduplicated initialBalance or zero-configured initialBalance) arrived on the
        // target day itself before/at the earliest trading deal, include that opening funding as Day-1 baseline.
        if (balance.compareTo(BigDecimal.ZERO) <= 0 && !balanceDeals.isEmpty()) {
            Instant earliestTradingTime = mt5DealRepository.findEarliestTradingDealTimeUtc(account.getId()).orElse(null);
            for (Mt5Deal d : balanceDeals) {
                boolean onTargetDay = !d.getDealTimeUtc().isBefore(dayStartUtc) && d.getDealTimeUtc().isBefore(dayEndUtc);
                boolean beforeOrAtFirstTrade = earliestTradingTime == null || !d.getDealTimeUtc().isAfter(earliestTradingTime);
                if (onTargetDay && beforeOrAtFirstTrade) {
                    balance = balance.add(d.getProfit()).setScale(4, RoundingMode.HALF_UP);
                }
            }
        }

        return balance;
    }

    private StreakInfo computeCurrentLosingStreak(List<Trade> closedTrades) {
        int count = 0;
        String firstLosingTradeId = null;
        for (int i = closedTrades.size() - 1; i >= 0; i--) {
            Trade t = closedTrades.get(i);
            if (t.getRealizedNetPnl().compareTo(BigDecimal.ZERO) < 0) {
                count++;
                firstLosingTradeId = t.getId();
            } else {
                break;
            }
        }
        return new StreakInfo(count, firstLosingTradeId);
    }

    private String validateAndNormalizeNotifyChannels(String raw) {
        if (raw == null || raw.isBlank()) {
            return "DISCORD";
        }
        String trimmed = raw.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.contains("http://") || lower.contains("https://") || lower.contains("://") || lower.contains("/")) {
            throw BusinessException.badRequest(
                "INVALID_NOTIFY_CHANNELS",
                "notifyChannels must contain channel names only (e.g. DISCORD), never webhook URLs"
            );
        }
        List<String> channels = Arrays.stream(trimmed.split(","))
            .map(s -> s.trim().toUpperCase(Locale.ROOT))
            .filter(s -> !s.isEmpty())
            .distinct()
            .toList();
        for (String channel : channels) {
            if (!ALLOWED_CHANNEL_NAMES.contains(channel)) {
                throw BusinessException.badRequest(
                    "INVALID_NOTIFY_CHANNELS",
                    "Unsupported notification channel: " + channel + " (allowed: DISCORD, IN_APP)"
                );
            }
        }
        return channels.isEmpty() ? null : channels.stream().collect(Collectors.joining(","));
    }

    private record StreakInfo(int count, String firstLosingTradeId) {
    }
}
