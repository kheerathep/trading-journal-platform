package com.tradingjournal.platform.intelligence;

import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.common.exception.BusinessException;
import com.tradingjournal.platform.intelligence.dto.DataQualityReportResponse;
import com.tradingjournal.platform.intelligence.dto.DataQualitySnapshotResponse;
import com.tradingjournal.platform.mt5.Mt5DealRepository;
import com.tradingjournal.platform.mt5.Mt5IntegrationRepository;
import com.tradingjournal.platform.trade.Trade;
import com.tradingjournal.platform.trade.TradeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class GoldMartService {

    private static final BigDecimal ZERO_4 = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal HUNDRED_4 = new BigDecimal("100.0000");
    private static final BigDecimal HUNDRED_2 = new BigDecimal("100.00");
    private static final BigDecimal SCORE_80 = new BigDecimal("80.00");
    private static final BigDecimal SCORE_50 = new BigDecimal("50.00");
    private static final BigDecimal SCORE_25 = new BigDecimal("25.00");
    private static final BigDecimal RECONCILIATION_TOLERANCE = new BigDecimal("0.0100");

    private static final BigDecimal WEIGHT_ACCURACY = new BigDecimal("0.35");
    private static final BigDecimal WEIGHT_LINEAGE = new BigDecimal("0.25");
    private static final BigDecimal WEIGHT_COMPLETENESS = new BigDecimal("0.20");
    private static final BigDecimal WEIGHT_FRESHNESS = new BigDecimal("0.20");

    private static final long ONE_HOUR_SECONDS = 3600L;
    private static final long ONE_DAY_SECONDS = 86400L;
    private static final long SEVEN_DAYS_SECONDS = 604800L;
    private static final int MAX_SNAPSHOT_RETENTION = 50;

    private final TradingAccountRepository tradingAccountRepository;
    private final TradeRepository tradeRepository;
    private final Mt5DealRepository mt5DealRepository;
    private final Mt5IntegrationRepository mt5IntegrationRepository;
    private final FactDailyTradingMetricRepository factDailyTradingMetricRepository;
    private final DataQualitySnapshotRepository dataQualitySnapshotRepository;
    private final BehavioralAnomalyDetector behavioralAnomalyDetector;
    private final JdbcTemplate jdbcTemplate;

    @Transactional
    public DataQualityReportResponse rebuildDailyMartAndSnapshot(String tradingAccountId) {
        TradingAccount account = tradingAccountRepository.findByIdForUpdate(tradingAccountId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));
        return rebuildDailyMartAndSnapshotInternal(account);
    }

    @Transactional
    public DataQualityReportResponse rebuildDailyMartAndSnapshotForOwner(String tradingAccountId, String userId) {
        TradingAccount account = tradingAccountRepository.findByIdAndUserIdForUpdate(tradingAccountId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));
        return rebuildDailyMartAndSnapshotInternal(account);
    }

    private DataQualityReportResponse rebuildDailyMartAndSnapshotInternal(TradingAccount account) {
        String tradingAccountId = account.getId();
        ZoneId accountZone = resolveZone(account.getTimezone());
        List<Trade> closedTrades = tradeRepository
            .findAllByTradingAccountIdAndStatusOrderByClosedAtUtcAscIdAsc(tradingAccountId, Trade.Status.CLOSED);

        BehavioralAnomalyDetector.AnomalyAnalysis anomalyAnalysis =
            behavioralAnomalyDetector.analyze(closedTrades, accountZone);
        Set<String> revengeTradeIds = anomalyAnalysis != null && anomalyAnalysis.revengeTradeIds() != null
            ? anomalyAnalysis.revengeTradeIds()
            : Set.of();
        Set<String> lotSpikeTradeIds = anomalyAnalysis != null && anomalyAnalysis.lotSpikeZScores() != null
            ? anomalyAnalysis.lotSpikeZScores().keySet()
            : Set.of();

        Map<LocalDate, List<Trade>> tradesByDate = new TreeMap<>();
        for (Trade trade : closedTrades) {
            Instant referenceTime = trade.getClosedAtUtc() != null
                ? trade.getClosedAtUtc()
                : (trade.getOpenedAtUtc() != null ? trade.getOpenedAtUtc() : trade.getCreatedAt());
            if (referenceTime == null) {
                continue;
            }
            LocalDate localDate = referenceTime.atZone(accountZone).toLocalDate();
            tradesByDate.computeIfAbsent(localDate, ignored -> new ArrayList<>()).add(trade);
        }

        List<FactDailyTradingMetric> existingRows =
            factDailyTradingMetricRepository.findAllByTradingAccountIdOrderByTradeDateLocalAsc(tradingAccountId);
        Map<LocalDate, FactDailyTradingMetric> existingByDate = new HashMap<>();
        for (FactDailyTradingMetric existing : existingRows) {
            existingByDate.put(existing.getTradeDateLocal(), existing);
        }

        List<FactDailyTradingMetric> staleRows = new ArrayList<>();
        for (FactDailyTradingMetric existing : existingRows) {
            if (!tradesByDate.containsKey(existing.getTradeDateLocal())) {
                staleRows.add(existing);
            }
        }
        if (!staleRows.isEmpty()) {
            factDailyTradingMetricRepository.deleteAll(staleRows);
        }

        Instant refreshedAt = Instant.now();
        List<FactDailyTradingMetric> rowsToSave = new ArrayList<>();
        for (Map.Entry<LocalDate, List<Trade>> entry : tradesByDate.entrySet()) {
            LocalDate date = entry.getKey();
            List<Trade> dayTrades = entry.getValue();

            DailyAggregate aggregate = aggregateDay(dayTrades, revengeTradeIds, lotSpikeTradeIds);
            FactDailyTradingMetric existing = existingByDate.get(date);
            if (existing == null) {
                FactDailyTradingMetric created = FactDailyTradingMetric.builder()
                    .tradingAccount(account)
                    .tradeDateLocal(date)
                    .build();
                applyDailyAggregate(created, aggregate, refreshedAt);
                rowsToSave.add(created);
            } else if (hasDailyMetricChanged(existing, aggregate)) {
                applyDailyAggregate(existing, aggregate, refreshedAt);
                rowsToSave.add(existing);
            }
        }

        if (!rowsToSave.isEmpty()) {
            factDailyTradingMetricRepository.saveAll(rowsToSave);
        }
        if (!staleRows.isEmpty() || !rowsToSave.isEmpty()) {
            factDailyTradingMetricRepository.flush();
        }

        LiveQualityMetrics metrics = computeLiveQualityMetrics(account);
        Instant evaluatedAt = Instant.now();
        DataQualitySnapshot snapshot = DataQualitySnapshot.builder()
            .tradingAccount(account)
            .bronzeDealCount(metrics.bronzeDealCount())
            .silverTradeCount(metrics.silverTradeCount())
            .goldDailyRowCount(metrics.goldDailyRowCount())
            .unallocatedTradingDeals(metrics.unallocatedTradingDeals())
            .incompleteTradeCount(metrics.incompleteTradeCount())
            .bronzeNetPnl(metrics.bronzeNetPnl())
            .silverNetPnl(metrics.silverNetPnl())
            .reconciliationDiff(metrics.reconciliationDiff())
            .reconciliationPassed(metrics.reconciliationPassed())
            .journalCompletenessPct(metrics.journalCompletenessPct())
            .ingestionLagSeconds(metrics.ingestionLagSeconds())
            .overallQualityScore(metrics.overallQualityScore())
            .evaluatedAtUtc(evaluatedAt)
            .build();
        dataQualitySnapshotRepository.saveAndFlush(snapshot);
        pruneOldSnapshots(tradingAccountId, snapshot.getId());

        return buildReportResponse(account, metrics);
    }

    @Transactional(readOnly = true)
    public DataQualityReportResponse evaluateLiveDataQuality(TradingAccount account) {
        LiveQualityMetrics metrics = computeLiveQualityMetrics(account);
        return buildReportResponse(account, metrics);
    }

    private DailyAggregate aggregateDay(
        List<Trade> dayTrades,
        Set<String> revengeTradeIds,
        Set<String> lotSpikeTradeIds
    ) {
        int winning = 0;
        int losing = 0;
        int breakeven = 0;
        BigDecimal grossProfit = ZERO_4;
        BigDecimal grossLossAbs = ZERO_4;
        BigDecimal netPnl = ZERO_4;
        BigDecimal commissionTotal = ZERO_4;
        BigDecimal swapTotal = ZERO_4;
        BigDecimal feeTotal = ZERO_4;
        BigDecimal totalVolume = ZERO_4;

        long holdingSecondsSum = 0L;
        int holdingCount = 0;
        BigDecimal rMultipleSum = BigDecimal.ZERO;
        int rMultipleCount = 0;

        int taggedCount = 0;
        int revengeCount = 0;
        int lotSpikeCount = 0;

        for (Trade trade : dayTrades) {
            BigDecimal tradeNet = safeScale4(trade.getRealizedNetPnl());
            int cmp = tradeNet.compareTo(BigDecimal.ZERO);
            if (cmp > 0) {
                winning++;
                grossProfit = grossProfit.add(tradeNet);
            } else if (cmp < 0) {
                losing++;
                grossLossAbs = grossLossAbs.add(tradeNet.abs());
            } else {
                breakeven++;
            }

            netPnl = netPnl.add(tradeNet);
            commissionTotal = commissionTotal.add(safeScale4(trade.getCommissionTotal()));
            swapTotal = swapTotal.add(safeScale4(trade.getSwapTotal()));
            feeTotal = feeTotal.add(safeScale4(trade.getFeeTotal()));

            BigDecimal closedVol = safeScale4(trade.getClosedVolume());
            BigDecimal openedVol = safeScale4(trade.getOpenedVolume());
            totalVolume = totalVolume.add(closedVol.compareTo(BigDecimal.ZERO) > 0 ? closedVol : openedVol);

            if (trade.getOpenedAtUtc() != null && trade.getClosedAtUtc() != null) {
                long sec = Math.max(0L, Duration.between(trade.getOpenedAtUtc(), trade.getClosedAtUtc()).getSeconds());
                holdingSecondsSum += sec;
                holdingCount++;
            }

            if (trade.getRMultiple() != null) {
                rMultipleSum = rMultipleSum.add(trade.getRMultiple());
                rMultipleCount++;
            }

            if (isJournalTagged(trade)) {
                taggedCount++;
            }
            if (trade.getId() != null && revengeTradeIds.contains(trade.getId())) {
                revengeCount++;
            }
            if (trade.getId() != null && lotSpikeTradeIds.contains(trade.getId())) {
                lotSpikeCount++;
            }
        }

        long avgHoldingSeconds = holdingCount > 0
            ? BigDecimal.valueOf(holdingSecondsSum)
                .divide(BigDecimal.valueOf(holdingCount), 0, RoundingMode.HALF_UP)
                .longValue()
            : 0L;

        BigDecimal avgRMultiple = rMultipleCount > 0
            ? rMultipleSum.divide(BigDecimal.valueOf(rMultipleCount), 4, RoundingMode.HALF_UP)
            : null;

        return new DailyAggregate(
            dayTrades.size(),
            winning,
            losing,
            breakeven,
            grossProfit.setScale(4, RoundingMode.HALF_UP),
            grossLossAbs.setScale(4, RoundingMode.HALF_UP),
            netPnl.setScale(4, RoundingMode.HALF_UP),
            commissionTotal.setScale(4, RoundingMode.HALF_UP),
            swapTotal.setScale(4, RoundingMode.HALF_UP),
            feeTotal.setScale(4, RoundingMode.HALF_UP),
            totalVolume.setScale(4, RoundingMode.HALF_UP),
            avgHoldingSeconds,
            avgRMultiple,
            taggedCount,
            revengeCount,
            lotSpikeCount
        );
    }

    private boolean hasDailyMetricChanged(FactDailyTradingMetric existing, DailyAggregate next) {
        return existing.getClosedTradeCount() != next.closedTradeCount()
            || existing.getWinningTrades() != next.winningTrades()
            || existing.getLosingTrades() != next.losingTrades()
            || existing.getBreakevenTrades() != next.breakevenTrades()
            || !decimalsEqual(existing.getGrossProfit(), next.grossProfit())
            || !decimalsEqual(existing.getGrossLossAbs(), next.grossLossAbs())
            || !decimalsEqual(existing.getNetPnl(), next.netPnl())
            || !decimalsEqual(existing.getCommissionTotal(), next.commissionTotal())
            || !decimalsEqual(existing.getSwapTotal(), next.swapTotal())
            || !decimalsEqual(existing.getFeeTotal(), next.feeTotal())
            || !decimalsEqual(existing.getTotalVolume(), next.totalVolume())
            || existing.getAvgHoldingSeconds() != next.avgHoldingSeconds()
            || !decimalsEqual(existing.getAvgRMultiple(), next.avgRMultiple())
            || existing.getTaggedTradeCount() != next.taggedTradeCount()
            || existing.getRevengeTradeCount() != next.revengeTradeCount()
            || existing.getLotSpikeTradeCount() != next.lotSpikeTradeCount();
    }

    private void applyDailyAggregate(FactDailyTradingMetric metric, DailyAggregate aggregate, Instant refreshedAt) {
        metric.setClosedTradeCount(aggregate.closedTradeCount());
        metric.setWinningTrades(aggregate.winningTrades());
        metric.setLosingTrades(aggregate.losingTrades());
        metric.setBreakevenTrades(aggregate.breakevenTrades());
        metric.setGrossProfit(aggregate.grossProfit());
        metric.setGrossLossAbs(aggregate.grossLossAbs());
        metric.setNetPnl(aggregate.netPnl());
        metric.setCommissionTotal(aggregate.commissionTotal());
        metric.setSwapTotal(aggregate.swapTotal());
        metric.setFeeTotal(aggregate.feeTotal());
        metric.setTotalVolume(aggregate.totalVolume());
        metric.setAvgHoldingSeconds(aggregate.avgHoldingSeconds());
        metric.setAvgRMultiple(aggregate.avgRMultiple());
        metric.setTaggedTradeCount(aggregate.taggedTradeCount());
        metric.setRevengeTradeCount(aggregate.revengeTradeCount());
        metric.setLotSpikeTradeCount(aggregate.lotSpikeTradeCount());
        metric.setRefreshedAtUtc(refreshedAt);
    }

    private void pruneOldSnapshots(String tradingAccountId, String newestSnapshotId) {
        List<String> staleIds = jdbcTemplate.queryForList(
            """
                SELECT id
                FROM (
                    SELECT id,
                           ROW_NUMBER() OVER (
                               ORDER BY CASE WHEN id = ? THEN 0 ELSE 1 END,
                                        evaluated_at_utc DESC,
                                        id DESC
                           ) AS rn
                    FROM data_quality_snapshots
                    WHERE trading_account_id = ?
                ) ranked
                WHERE rn > ?
                """,
            String.class,
            newestSnapshotId,
            tradingAccountId,
            MAX_SNAPSHOT_RETENTION
        );
        if (!staleIds.isEmpty()) {
            jdbcTemplate.batchUpdate(
                "DELETE FROM data_quality_snapshots WHERE trading_account_id = ? AND id = ?",
                staleIds,
                500,
                (ps, id) -> {
                    ps.setString(1, tradingAccountId);
                    ps.setString(2, id);
                }
            );
        }
    }

    private static boolean decimalsEqual(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.compareTo(b) == 0;
    }

    private LiveQualityMetrics computeLiveQualityMetrics(TradingAccount account) {
        String accountId = account.getId();

        int bronzeDealCount = Math.toIntExact(mt5DealRepository.countByTradingAccountId(accountId));
        int silverTradeCount = Math.toIntExact(tradeRepository.countByTradingAccountId(accountId));
        int goldDailyRowCount = Math.toIntExact(factDailyTradingMetricRepository.countByTradingAccountId(accountId));

        int allocationRowCount = queryCount(
            """
                SELECT COUNT(*)
                FROM trade_deal_allocations a
                INNER JOIN trades t ON t.id = a.trade_id
                WHERE t.trading_account_id = ?
                """,
            accountId
        );

        int unallocatedTradingDeals = queryCount(
            """
                SELECT COUNT(*)
                FROM mt5_deals d
                LEFT JOIN trade_deal_allocations a ON a.deal_id = d.id
                WHERE d.trading_account_id = ?
                  AND d.is_trading_deal = TRUE
                  AND a.id IS NULL
                """,
            accountId
        );

        int totalTradingDeals = queryCount(
            """
                SELECT COUNT(*)
                FROM mt5_deals d
                WHERE d.trading_account_id = ?
                  AND d.is_trading_deal = TRUE
                """,
            accountId
        );

        int incompleteTradeCount = Math.toIntExact(
            tradeRepository.countByTradingAccountIdAndStatus(accountId, Trade.Status.INCOMPLETE)
        );

        BigDecimal bronzeNetPnl = queryDecimal(
            """
                SELECT COALESCE(SUM(d.profit + d.commission + d.swap + d.fee), 0)
                FROM mt5_deals d
                WHERE d.trading_account_id = ?
                  AND d.is_trading_deal = TRUE
                """,
            accountId
        );

        BigDecimal silverNetPnl = queryDecimal(
            """
                SELECT COALESCE(SUM(t.realized_net_pnl), 0)
                FROM trades t
                WHERE t.trading_account_id = ?
                """,
            accountId
        );

        BigDecimal reconciliationDiff = silverNetPnl.subtract(bronzeNetPnl).setScale(4, RoundingMode.HALF_UP);
        boolean reconciliationPassed = reconciliationDiff.abs().compareTo(RECONCILIATION_TOLERANCE) <= 0;

        BigDecimal journalCompletenessPct = queryJournalCompletenessPct(accountId);

        Instant now = Instant.now();
        Instant lastSyncAtUtc = mt5IntegrationRepository.findByTradingAccountId(accountId)
            .map(integration -> integration.getLastSuccessfulSyncAtUtc() != null
                ? integration.getLastSuccessfulSyncAtUtc()
                : integration.getLastHeartbeatAtUtc())
            .orElse(null);

        Long ingestionLagSeconds = lastSyncAtUtc != null
            ? Math.max(0L, Duration.between(lastSyncAtUtc, now).getSeconds())
            : null;

        Instant lastMartRefreshAtUtc = queryMaxRefreshedAtUtc(accountId);

        BigDecimal accuracyScore = computeAccuracyScore(reconciliationPassed, reconciliationDiff);
        BigDecimal lineageScore = computeLineageScore(totalTradingDeals, unallocatedTradingDeals, silverTradeCount, incompleteTradeCount);
        BigDecimal completenessScore = journalCompletenessPct.setScale(2, RoundingMode.HALF_UP);
        BigDecimal freshnessScore = computeFreshnessScore(ingestionLagSeconds);

        BigDecimal overallQualityScore = accuracyScore.multiply(WEIGHT_ACCURACY)
            .add(lineageScore.multiply(WEIGHT_LINEAGE))
            .add(completenessScore.multiply(WEIGHT_COMPLETENESS))
            .add(freshnessScore.multiply(WEIGHT_FRESHNESS))
            .max(BigDecimal.ZERO)
            .min(HUNDRED)
            .setScale(2, RoundingMode.HALF_UP);

        return new LiveQualityMetrics(
            bronzeDealCount,
            silverTradeCount,
            goldDailyRowCount,
            allocationRowCount,
            unallocatedTradingDeals,
            incompleteTradeCount,
            bronzeNetPnl,
            silverNetPnl,
            reconciliationDiff,
            reconciliationPassed,
            journalCompletenessPct,
            ingestionLagSeconds,
            lastSyncAtUtc,
            lastMartRefreshAtUtc,
            accuracyScore,
            lineageScore,
            completenessScore,
            freshnessScore,
            overallQualityScore
        );
    }

    private DataQualityReportResponse buildReportResponse(TradingAccount account, LiveQualityMetrics metrics) {
        List<DataQualitySnapshotResponse> recentSnapshots = dataQualitySnapshotRepository
            .findTop10ByTradingAccountIdOrderByEvaluatedAtUtcDesc(account.getId())
            .stream()
            .map(this::toSnapshotResponse)
            .toList();

        return new DataQualityReportResponse(
            account.getId(),
            account.getAccountName(),
            account.getCurrency(),
            metrics.bronzeDealCount(),
            metrics.silverTradeCount(),
            metrics.goldDailyRowCount(),
            metrics.allocationRowCount(),
            metrics.unallocatedTradingDeals(),
            metrics.incompleteTradeCount(),
            metrics.bronzeNetPnl(),
            metrics.silverNetPnl(),
            metrics.reconciliationDiff(),
            metrics.reconciliationPassed(),
            metrics.journalCompletenessPct(),
            metrics.ingestionLagSeconds(),
            metrics.lastSyncAtUtc(),
            metrics.lastMartRefreshAtUtc(),
            metrics.accuracyScore(),
            metrics.lineageScore(),
            metrics.completenessScore(),
            metrics.freshnessScore(),
            metrics.overallQualityScore(),
            recentSnapshots
        );
    }

    private DataQualitySnapshotResponse toSnapshotResponse(DataQualitySnapshot snapshot) {
        return new DataQualitySnapshotResponse(
            snapshot.getId(),
            snapshot.getBronzeDealCount(),
            snapshot.getSilverTradeCount(),
            snapshot.getGoldDailyRowCount(),
            snapshot.getUnallocatedTradingDeals(),
            snapshot.getIncompleteTradeCount(),
            safeScale4(snapshot.getBronzeNetPnl()),
            safeScale4(snapshot.getSilverNetPnl()),
            safeScale4(snapshot.getReconciliationDiff()),
            snapshot.isReconciliationPassed(),
            safeScale4(snapshot.getJournalCompletenessPct()),
            snapshot.getIngestionLagSeconds(),
            snapshot.getOverallQualityScore() != null
                ? snapshot.getOverallQualityScore().setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
            snapshot.getEvaluatedAtUtc()
        );
    }

    private BigDecimal computeAccuracyScore(boolean reconciliationPassed, BigDecimal reconciliationDiff) {
        if (reconciliationPassed) {
            return HUNDRED_2;
        }
        BigDecimal penalty = reconciliationDiff.abs().min(HUNDRED);
        return HUNDRED.subtract(penalty).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal computeLineageScore(
        int totalTradingDeals,
        int unallocatedTradingDeals,
        int silverTradeCount,
        int incompleteTradeCount
    ) {
        if (totalTradingDeals == 0 && incompleteTradeCount == 0) {
            return HUNDRED_2;
        }
        BigDecimal unallocatedPenalty = totalTradingDeals > 0
            ? BigDecimal.valueOf(unallocatedTradingDeals)
                .multiply(HUNDRED)
                .divide(BigDecimal.valueOf(totalTradingDeals), 4, RoundingMode.HALF_UP)
            : BigDecimal.ZERO;
        BigDecimal incompletePenalty = silverTradeCount > 0
            ? BigDecimal.valueOf(incompleteTradeCount)
                .multiply(HUNDRED)
                .divide(BigDecimal.valueOf(silverTradeCount), 4, RoundingMode.HALF_UP)
            : BigDecimal.ZERO;

        return HUNDRED.subtract(unallocatedPenalty)
            .subtract(incompletePenalty)
            .max(BigDecimal.ZERO)
            .min(HUNDRED)
            .setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal computeFreshnessScore(Long ingestionLagSeconds) {
        if (ingestionLagSeconds == null || ingestionLagSeconds <= ONE_HOUR_SECONDS) {
            return HUNDRED_2;
        }
        if (ingestionLagSeconds <= ONE_DAY_SECONDS) {
            return SCORE_80;
        }
        if (ingestionLagSeconds <= SEVEN_DAYS_SECONDS) {
            return SCORE_50;
        }
        return SCORE_25;
    }

    private BigDecimal queryJournalCompletenessPct(String accountId) {
        BigDecimal pct = jdbcTemplate.queryForObject(
            """
                SELECT
                    COUNT(*) AS closed_count,
                    COALESCE(SUM(CASE
                        WHEN (t.strategy_tag IS NOT NULL AND TRIM(t.strategy_tag) <> '')
                          OR (t.emotion_tag IS NOT NULL AND TRIM(t.emotion_tag) <> '')
                        THEN 1 ELSE 0 END), 0) AS tagged_count
                FROM trades t
                WHERE t.trading_account_id = ?
                  AND t.status = 'CLOSED'
                """,
            (rs, rowNum) -> {
                long closedCount = rs.getLong("closed_count");
                long taggedCount = rs.getLong("tagged_count");
                if (closedCount == 0L) {
                    return HUNDRED_4;
                }
                return BigDecimal.valueOf(taggedCount)
                    .multiply(HUNDRED)
                    .divide(BigDecimal.valueOf(closedCount), 4, RoundingMode.HALF_UP);
            },
            accountId
        );
        return pct != null ? pct : HUNDRED_4;
    }

    private Instant queryMaxRefreshedAtUtc(String accountId) {
        return jdbcTemplate.query(
            """
                SELECT MAX(refreshed_at_utc)
                FROM fact_daily_trading_metrics
                WHERE trading_account_id = ?
                """,
            rs -> {
                if (!rs.next()) {
                    return null;
                }
                LocalDateTime ldt = rs.getObject(1, LocalDateTime.class);
                return ldt != null ? ldt.toInstant(ZoneOffset.UTC) : null;
            },
            accountId
        );
    }

    private int queryCount(String sql, String accountId) {
        Long count = jdbcTemplate.queryForObject(sql, Long.class, accountId);
        return count != null ? Math.toIntExact(count) : 0;
    }

    private BigDecimal queryDecimal(String sql, String accountId) {
        BigDecimal value = jdbcTemplate.queryForObject(sql, BigDecimal.class, accountId);
        return value != null ? value.setScale(4, RoundingMode.HALF_UP) : ZERO_4;
    }

    private boolean isJournalTagged(Trade trade) {
        return (trade.getStrategyTag() != null && !trade.getStrategyTag().isBlank())
            || (trade.getEmotionTag() != null && !trade.getEmotionTag().isBlank());
    }

    private BigDecimal safeScale4(BigDecimal value) {
        return value != null ? value.setScale(4, RoundingMode.HALF_UP) : ZERO_4;
    }

    private ZoneId resolveZone(String timezone) {
        if (timezone == null || timezone.isBlank()) {
            return ZoneOffset.UTC;
        }
        try {
            return ZoneId.of(timezone.trim());
        } catch (DateTimeException ex) {
            log.warn("Invalid account timezone '{}'; falling back to UTC", timezone);
            return ZoneOffset.UTC;
        }
    }

    private record DailyAggregate(
        int closedTradeCount,
        int winningTrades,
        int losingTrades,
        int breakevenTrades,
        BigDecimal grossProfit,
        BigDecimal grossLossAbs,
        BigDecimal netPnl,
        BigDecimal commissionTotal,
        BigDecimal swapTotal,
        BigDecimal feeTotal,
        BigDecimal totalVolume,
        long avgHoldingSeconds,
        BigDecimal avgRMultiple,
        int taggedTradeCount,
        int revengeTradeCount,
        int lotSpikeTradeCount
    ) {
    }

    private record LiveQualityMetrics(
        int bronzeDealCount,
        int silverTradeCount,
        int goldDailyRowCount,
        int allocationRowCount,
        int unallocatedTradingDeals,
        int incompleteTradeCount,
        BigDecimal bronzeNetPnl,
        BigDecimal silverNetPnl,
        BigDecimal reconciliationDiff,
        boolean reconciliationPassed,
        BigDecimal journalCompletenessPct,
        Long ingestionLagSeconds,
        Instant lastSyncAtUtc,
        Instant lastMartRefreshAtUtc,
        BigDecimal accuracyScore,
        BigDecimal lineageScore,
        BigDecimal completenessScore,
        BigDecimal freshnessScore,
        BigDecimal overallQualityScore
    ) {
    }
}
