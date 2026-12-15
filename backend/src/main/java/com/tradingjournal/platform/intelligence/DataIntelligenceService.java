package com.tradingjournal.platform.intelligence;

import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.common.exception.BusinessException;
import com.tradingjournal.platform.intelligence.dto.AnomalySummaryResponse;
import com.tradingjournal.platform.intelligence.dto.DailyMartRowResponse;
import com.tradingjournal.platform.intelligence.dto.DataIntelligenceOverviewResponse;
import com.tradingjournal.platform.intelligence.dto.DataQualityReportResponse;
import com.tradingjournal.platform.intelligence.dto.DimensionSliceResponse;
import com.tradingjournal.platform.intelligence.dto.GoldTradeExportRow;
import com.tradingjournal.platform.intelligence.dto.HeatmapCellResponse;
import com.tradingjournal.platform.intelligence.dto.QuantMetricsResponse;
import com.tradingjournal.platform.trade.Trade;
import com.tradingjournal.platform.trade.TradeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class DataIntelligenceService {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal TWO = new BigDecimal("2");
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal NEG_HUNDRED = new BigDecimal("-100");
    private static final String UNTAGGED = "UNTAGGED";

    private static final List<String> SESSION_ORDER = List.of(
        "ASIA", "LONDON", "LONDON_NY_OVERLAP", "NEW_YORK", "OFF_HOURS"
    );

    private static final List<String> HOLDING_BUCKET_ORDER = List.of(
        "SCALP_LT_15M", "INTRADAY_15M_2H", "SESSION_2H_24H", "SWING_GT_24H", "UNKNOWN"
    );

    private static final String CSV_HEADER = String.join(",",
        "trade_id",
        "trading_account_id",
        "account_name",
        "currency",
        "timezone",
        "symbol",
        "direction",
        "status",
        "opened_at_utc",
        "closed_at_utc",
        "opened_volume",
        "closed_volume",
        "avg_entry_price",
        "avg_exit_price",
        "realized_gross_pnl",
        "commission_total",
        "swap_total",
        "fee_total",
        "realized_net_pnl",
        "initial_risk_amount",
        "r_multiple",
        "strategy_tag",
        "emotion_tag",
        "mistake_tags",
        "rating",
        "trading_session",
        "open_hour_utc",
        "open_day_of_week",
        "holding_duration_sec",
        "holding_bucket",
        "outcome",
        "total_cost_abs",
        "is_journal_tagged"
    );

    private final TradingAccountRepository tradingAccountRepository;
    private final TradeRepository tradeRepository;
    private final FactDailyTradingMetricRepository factDailyTradingMetricRepository;
    private final GoldMartService goldMartService;
    private final BehavioralAnomalyDetector behavioralAnomalyDetector;
    private final JdbcTemplate jdbcTemplate;

    @Transactional(readOnly = true)
    public DataIntelligenceOverviewResponse getOverview(
        String accountId,
        String userId,
        Instant fromUtc,
        Instant toUtc
    ) {
        validateInstantRange(fromUtc, toUtc);
        TradingAccount account = findOwnedAccount(accountId, userId);
        ZoneId accountZone = resolveZone(account.getTimezone());

        List<Trade> allClosed = tradeRepository.findAllByTradingAccountIdAndStatusOrderByClosedAtUtcAscIdAsc(
            account.getId(), Trade.Status.CLOSED
        );

        List<Trade> filteredClosed = allClosed.stream()
            .filter(t -> isWithinRange(t.getClosedAtUtc(), fromUtc, toUtc))
            .toList();

        QuantMetricsResponse quant = computeQuantMetrics(filteredClosed);
        List<DimensionSliceResponse> bySession = computeDimensionSlices(
            filteredClosed,
            t -> classifySession(coalesceTimestamp(t.getOpenedAtUtc(), t.getClosedAtUtc())),
            true,
            SESSION_ORDER
        );
        List<DimensionSliceResponse> bySymbol = computeDimensionSlices(
            filteredClosed,
            t -> (t.getSymbol() == null || t.getSymbol().isBlank()) ? "UNKNOWN" : t.getSymbol().trim(),
            false,
            null
        );
        List<DimensionSliceResponse> byStrategy = computeDimensionSlices(
            filteredClosed,
            t -> normalizeTag(t.getStrategyTag()),
            false,
            null
        );
        List<DimensionSliceResponse> byEmotion = computeDimensionSlices(
            filteredClosed,
            t -> normalizeTag(t.getEmotionTag()),
            false,
            null
        );
        List<DimensionSliceResponse> byHoldingBucket = computeDimensionSlices(
            filteredClosed,
            t -> classifyHoldingBucket(t.getOpenedAtUtc(), t.getClosedAtUtc()),
            true,
            HOLDING_BUCKET_ORDER
        );

        List<HeatmapCellResponse> heatmap = computeHeatmap(filteredClosed, accountZone);
        AnomalySummaryResponse anomalies = behavioralAnomalyDetector
            .analyze(allClosed, accountZone, fromUtc, toUtc)
            .summary();

        return new DataIntelligenceOverviewResponse(
            account.getId(),
            account.getAccountName(),
            account.getCurrency(),
            account.getTimezone(),
            fromUtc,
            toUtc,
            quant,
            bySession,
            bySymbol,
            byStrategy,
            byEmotion,
            byHoldingBucket,
            heatmap,
            anomalies
        );
    }

    @Transactional(readOnly = true)
    public DataQualityReportResponse getDataQuality(String accountId, String userId) {
        TradingAccount account = findOwnedAccount(accountId, userId);
        return goldMartService.evaluateLiveDataQuality(account);
    }

    @Transactional(readOnly = true)
    public List<DailyMartRowResponse> getDailyMart(
        String accountId,
        String userId,
        LocalDate fromDate,
        LocalDate toDate
    ) {
        validateLocalDateRange(fromDate, toDate);
        TradingAccount account = findOwnedAccount(accountId, userId);

        List<FactDailyTradingMetric> rows;
        if (fromDate != null && toDate != null) {
            rows = factDailyTradingMetricRepository
                .findAllByTradingAccountIdAndTradeDateLocalBetweenOrderByTradeDateLocalAsc(
                    account.getId(), fromDate, toDate
                );
        } else {
            rows = factDailyTradingMetricRepository
                .findAllByTradingAccountIdOrderByTradeDateLocalAsc(account.getId())
                .stream()
                .filter(r -> fromDate == null || !r.getTradeDateLocal().isBefore(fromDate))
                .filter(r -> toDate == null || !r.getTradeDateLocal().isAfter(toDate))
                .toList();
        }

        return rows.stream()
            .map(this::toDailyMartRow)
            .toList();
    }

    public DataQualityReportResponse refreshGoldMart(String accountId, String userId) {
        return goldMartService.rebuildDailyMartAndSnapshotForOwner(accountId, userId);
    }

    @Transactional(readOnly = true)
    public List<GoldTradeExportRow> exportGoldTradesJson(
        String accountId,
        String userId,
        Instant fromUtc,
        Instant toUtc
    ) {
        validateInstantRange(fromUtc, toUtc);
        TradingAccount account = findOwnedAccount(accountId, userId);
        return queryGoldTradeFact(account.getId(), fromUtc, toUtc);
    }

    @Transactional(readOnly = true)
    public byte[] exportGoldTradesCsv(
        String accountId,
        String userId,
        Instant fromUtc,
        Instant toUtc
    ) {
        validateInstantRange(fromUtc, toUtc);
        TradingAccount account = findOwnedAccount(accountId, userId);
        List<GoldTradeExportRow> rows = queryGoldTradeFact(account.getId(), fromUtc, toUtc);
        return renderCsv(rows).getBytes(StandardCharsets.UTF_8);
    }

    public QuantMetricsResponse computeQuantMetrics(List<Trade> closedTrades) {
        if (closedTrades == null || closedTrades.isEmpty()) {
            return new QuantMetricsResponse(
                0, ZERO, ZERO, ZERO, ZERO,
                null, null, ZERO, null, null,
                null, null, null, null, ZERO,
                0, 0, 0L
            );
        }

        List<Trade> chronological = new ArrayList<>(closedTrades);
        chronological.sort(
            Comparator.comparing(Trade::getClosedAtUtc, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Trade::getId, Comparator.nullsLast(Comparator.naturalOrder()))
        );
        int n = chronological.size();

        int winning = 0;
        int losing = 0;
        int currentWinStreak = 0;
        int currentLossStreak = 0;
        int maxWinStreak = 0;
        int maxLossStreak = 0;

        BigDecimal netPnl = BigDecimal.ZERO;
        BigDecimal grossProfit = BigDecimal.ZERO;
        BigDecimal grossLossAbs = BigDecimal.ZERO;
        BigDecimal totalCostAbs = BigDecimal.ZERO;

        BigDecimal cumPnl = BigDecimal.ZERO;
        BigDecimal peakCumPnl = BigDecimal.ZERO;
        BigDecimal maxDrawdownAbs = BigDecimal.ZERO;

        long holdingSumSec = 0L;
        int holdingCount = 0;

        List<BigDecimal> pnls = new ArrayList<>(n);

        for (Trade t : chronological) {
            BigDecimal pnl = safeDecimal(t.getRealizedNetPnl());
            pnls.add(pnl);
            netPnl = netPnl.add(pnl);

            int cmp = pnl.compareTo(BigDecimal.ZERO);
            if (cmp > 0) {
                winning++;
                grossProfit = grossProfit.add(pnl);
                currentWinStreak++;
                currentLossStreak = 0;
                if (currentWinStreak > maxWinStreak) {
                    maxWinStreak = currentWinStreak;
                }
            } else if (cmp < 0) {
                losing++;
                grossLossAbs = grossLossAbs.add(pnl.abs());
                currentLossStreak++;
                currentWinStreak = 0;
                if (currentLossStreak > maxLossStreak) {
                    maxLossStreak = currentLossStreak;
                }
            } else {
                currentWinStreak = 0;
                currentLossStreak = 0;
            }

            BigDecimal tradeCost = safeDecimal(t.getCommissionTotal()).abs()
                .add(safeDecimal(t.getSwapTotal()).abs())
                .add(safeDecimal(t.getFeeTotal()).abs());
            totalCostAbs = totalCostAbs.add(tradeCost);

            cumPnl = cumPnl.add(pnl);
            if (cumPnl.compareTo(peakCumPnl) > 0) {
                peakCumPnl = cumPnl;
            }
            BigDecimal dd = peakCumPnl.subtract(cumPnl);
            if (dd.compareTo(maxDrawdownAbs) > 0) {
                maxDrawdownAbs = dd;
            }

            if (t.getOpenedAtUtc() != null && t.getClosedAtUtc() != null) {
                long sec = Math.max(0L, Duration.between(t.getOpenedAtUtc(), t.getClosedAtUtc()).getSeconds());
                holdingSumSec += sec;
                holdingCount++;
            }
        }

        BigDecimal countBd = BigDecimal.valueOf(n);
        BigDecimal scaledNetPnl = netPnl.setScale(4, RoundingMode.HALF_UP);
        BigDecimal scaledGrossProfit = grossProfit.setScale(4, RoundingMode.HALF_UP);
        BigDecimal scaledGrossLossAbs = grossLossAbs.setScale(4, RoundingMode.HALF_UP);
        BigDecimal scaledTotalCostAbs = totalCostAbs.setScale(4, RoundingMode.HALF_UP);

        BigDecimal winRatePct = BigDecimal.valueOf(winning)
            .multiply(HUNDRED)
            .divide(countBd, 4, RoundingMode.HALF_UP);

        BigDecimal profitFactor = scaledGrossLossAbs.compareTo(BigDecimal.ZERO) > 0
            ? scaledGrossProfit.divide(scaledGrossLossAbs, 4, RoundingMode.HALF_UP)
            : null;

        BigDecimal rawPayoffRatio = null;
        BigDecimal payoffRatio = null;
        if (losing > 0 && scaledGrossLossAbs.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal avgWin = winning == 0
                ? BigDecimal.ZERO
                : grossProfit.divide(BigDecimal.valueOf(winning), 8, RoundingMode.HALF_UP);
            BigDecimal avgLossAbs = grossLossAbs.divide(BigDecimal.valueOf(losing), 8, RoundingMode.HALF_UP);
            if (avgLossAbs.compareTo(BigDecimal.ZERO) > 0) {
                rawPayoffRatio = avgWin.divide(avgLossAbs, 8, RoundingMode.HALF_UP);
                payoffRatio = avgWin.divide(avgLossAbs, 4, RoundingMode.HALF_UP);
            }
        }

        BigDecimal expectancy = netPnl.divide(countBd, 4, RoundingMode.HALF_UP);

        BigDecimal kellyFractionPct = null;
        BigDecimal halfKellyFractionPct = null;
        int decisive = winning + losing;
        if (decisive > 0 && rawPayoffRatio != null && rawPayoffRatio.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal decisiveBd = BigDecimal.valueOf(decisive);
            BigDecimal winProb = BigDecimal.valueOf(winning).divide(decisiveBd, 8, RoundingMode.HALF_UP);
            BigDecimal lossProb = BigDecimal.valueOf(losing).divide(decisiveBd, 8, RoundingMode.HALF_UP);
            BigDecimal rawKellyPct = winProb
                .subtract(lossProb.divide(rawPayoffRatio, 8, RoundingMode.HALF_UP))
                .multiply(HUNDRED);
            BigDecimal clampedKelly = clamp(rawKellyPct, NEG_HUNDRED, HUNDRED)
                .setScale(4, RoundingMode.HALF_UP);
            kellyFractionPct = clampedKelly;
            halfKellyFractionPct = clampedKelly.divide(TWO, 4, RoundingMode.HALF_UP);
        }

        BigDecimal tradeSharpeRatio = null;
        BigDecimal tradeSortinoRatio = null;
        if (n >= 2) {
            BigDecimal mean = netPnl.divide(countBd, 8, RoundingMode.HALF_UP);
            BigDecimal sumSqDiff = BigDecimal.ZERO;
            BigDecimal sumDownsideSq = BigDecimal.ZERO;

            for (BigDecimal pnl : pnls) {
                BigDecimal diff = pnl.subtract(mean);
                sumSqDiff = sumSqDiff.add(diff.multiply(diff));
                if (pnl.compareTo(BigDecimal.ZERO) < 0) {
                    sumDownsideSq = sumDownsideSq.add(pnl.multiply(pnl));
                }
            }

            BigDecimal sampleVariance = sumSqDiff.divide(BigDecimal.valueOf(n - 1L), 12, RoundingMode.HALF_UP);
            if (sampleVariance.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal sampleStdDev = sampleVariance.sqrt(MathContext.DECIMAL64);
                if (sampleStdDev.compareTo(BigDecimal.ZERO) > 0) {
                    tradeSharpeRatio = mean.divide(sampleStdDev, 4, RoundingMode.HALF_UP);
                }
            }

            BigDecimal downsideVariance = sumDownsideSq.divide(countBd, 12, RoundingMode.HALF_UP);
            if (downsideVariance.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal downsideDev = downsideVariance.sqrt(MathContext.DECIMAL64);
                if (downsideDev.compareTo(BigDecimal.ZERO) > 0) {
                    tradeSortinoRatio = mean.divide(downsideDev, 4, RoundingMode.HALF_UP);
                }
            }
        }

        BigDecimal recoveryFactor = maxDrawdownAbs.compareTo(BigDecimal.ZERO) > 0
            ? netPnl.divide(maxDrawdownAbs, 4, RoundingMode.HALF_UP)
            : null;

        BigDecimal costDragPct = scaledGrossProfit.compareTo(BigDecimal.ZERO) > 0
            ? scaledTotalCostAbs.multiply(HUNDRED).divide(scaledGrossProfit, 4, RoundingMode.HALF_UP)
            : null;

        long avgHoldingSeconds = holdingCount == 0
            ? 0L
            : BigDecimal.valueOf(holdingSumSec)
                .divide(BigDecimal.valueOf(holdingCount), 0, RoundingMode.HALF_UP)
                .longValue();

        return new QuantMetricsResponse(
            n,
            scaledNetPnl,
            scaledGrossProfit,
            scaledGrossLossAbs,
            winRatePct,
            profitFactor,
            payoffRatio,
            expectancy,
            kellyFractionPct,
            halfKellyFractionPct,
            tradeSharpeRatio,
            tradeSortinoRatio,
            recoveryFactor,
            costDragPct,
            scaledTotalCostAbs,
            maxWinStreak,
            maxLossStreak,
            avgHoldingSeconds
        );
    }

    public static String classifySession(Instant timestampUtc) {
        if (timestampUtc == null) {
            return "OFF_HOURS";
        }
        int hour = timestampUtc.atZone(ZoneOffset.UTC).getHour();
        if (hour <= 6) {
            return "ASIA";
        }
        if (hour <= 11) {
            return "LONDON";
        }
        if (hour <= 15) {
            return "LONDON_NY_OVERLAP";
        }
        if (hour <= 20) {
            return "NEW_YORK";
        }
        return "OFF_HOURS";
    }

    public static String classifyHoldingBucket(Instant openedAtUtc, Instant closedAtUtc) {
        if (openedAtUtc == null || closedAtUtc == null) {
            return "UNKNOWN";
        }
        long sec = Math.max(0L, Duration.between(openedAtUtc, closedAtUtc).getSeconds());
        if (sec < 900L) {
            return "SCALP_LT_15M";
        }
        if (sec < 7200L) {
            return "INTRADAY_15M_2H";
        }
        if (sec < 86400L) {
            return "SESSION_2H_24H";
        }
        return "SWING_GT_24H";
    }

    /**
     * Neutralizes spreadsheet formula injection (CWE-1236) on user-editable text cells
     * by prefixing values starting with '=', '+', '-', '@', '\t', or '\r' with a single quote.
     */
    public static String sanitizeCsvCell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        if (startsWithFormulaChar(value) || startsWithFormulaChar(value.trim())) {
            return "'" + value;
        }
        return value;
    }

    public static String escapeCsvCell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        boolean needsQuoting = value.indexOf(',') >= 0
            || value.indexOf('"') >= 0
            || value.indexOf('\n') >= 0
            || value.indexOf('\r') >= 0;
        if (!needsQuoting) {
            return value;
        }
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private TradingAccount findOwnedAccount(String accountId, String userId) {
        return tradingAccountRepository.findByIdAndUserId(accountId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trading account not found"));
    }

    private List<DimensionSliceResponse> computeDimensionSlices(
        List<Trade> trades,
        java.util.function.Function<Trade, String> keyExtractor,
        boolean useCanonicalOrder,
        List<String> canonicalOrder
    ) {
        Map<String, SliceAccumulator> map = new LinkedHashMap<>();
        for (Trade t : trades) {
            String key = keyExtractor.apply(t);
            SliceAccumulator acc = map.computeIfAbsent(key, k -> new SliceAccumulator());
            acc.add(t);
        }

        List<DimensionSliceResponse> slices = new ArrayList<>(map.size());
        if (useCanonicalOrder && canonicalOrder != null) {
            for (String key : canonicalOrder) {
                SliceAccumulator acc = map.remove(key);
                if (acc != null) {
                    slices.add(acc.toResponse(key));
                }
            }
            for (Map.Entry<String, SliceAccumulator> entry : map.entrySet()) {
                slices.add(entry.getValue().toResponse(entry.getKey()));
            }
        } else {
            for (Map.Entry<String, SliceAccumulator> entry : map.entrySet()) {
                slices.add(entry.getValue().toResponse(entry.getKey()));
            }
            slices.sort(Comparator.comparingInt(DimensionSliceResponse::tradeCount).reversed()
                .thenComparing(DimensionSliceResponse::key));
        }

        return slices;
    }

    private List<HeatmapCellResponse> computeHeatmap(List<Trade> trades, ZoneId accountZone) {
        Map<HeatmapKey, HeatmapAccumulator> map = new TreeMap<>(
            Comparator.comparingInt(HeatmapKey::dayOfWeek).thenComparingInt(HeatmapKey::hourOfDay)
        );

        for (Trade t : trades) {
            Instant ts = coalesceTimestamp(t.getOpenedAtUtc(), t.getClosedAtUtc());
            if (ts == null) {
                continue;
            }
            ZonedDateTime local = ts.atZone(accountZone);
            HeatmapKey key = new HeatmapKey(local.getDayOfWeek().getValue(), local.getHour());
            HeatmapAccumulator acc = map.computeIfAbsent(key, k -> new HeatmapAccumulator());
            acc.add(safeDecimal(t.getRealizedNetPnl()));
        }

        List<HeatmapCellResponse> result = new ArrayList<>(map.size());
        for (Map.Entry<HeatmapKey, HeatmapAccumulator> entry : map.entrySet()) {
            HeatmapKey k = entry.getKey();
            HeatmapAccumulator acc = entry.getValue();
            BigDecimal winRatePct = acc.tradeCount == 0
                ? ZERO
                : BigDecimal.valueOf(acc.winningTrades)
                    .multiply(HUNDRED)
                    .divide(BigDecimal.valueOf(acc.tradeCount), 4, RoundingMode.HALF_UP);
            result.add(new HeatmapCellResponse(
                k.dayOfWeek(),
                k.hourOfDay(),
                acc.tradeCount,
                acc.winningTrades,
                acc.netPnl.setScale(4, RoundingMode.HALF_UP),
                winRatePct
            ));
        }
        return result;
    }

    private DailyMartRowResponse toDailyMartRow(FactDailyTradingMetric m) {
        return new DailyMartRowResponse(
            m.getTradeDateLocal(),
            m.getClosedTradeCount(),
            m.getWinningTrades(),
            m.getLosingTrades(),
            m.getBreakevenTrades(),
            safeDecimal(m.getGrossProfit()),
            safeDecimal(m.getGrossLossAbs()),
            safeDecimal(m.getNetPnl()),
            safeDecimal(m.getCommissionTotal()),
            safeDecimal(m.getSwapTotal()),
            safeDecimal(m.getFeeTotal()),
            safeDecimal(m.getTotalVolume()),
            m.getAvgHoldingSeconds(),
            m.getAvgRMultiple() != null ? m.getAvgRMultiple().setScale(4, RoundingMode.HALF_UP) : null,
            m.getTaggedTradeCount(),
            m.getRevengeTradeCount(),
            m.getLotSpikeTradeCount(),
            m.getRefreshedAtUtc()
        );
    }

    private List<GoldTradeExportRow> queryGoldTradeFact(String accountId, Instant fromUtc, Instant toUtc) {
        StringBuilder sql = new StringBuilder("""
            SELECT
                trade_id,
                trading_account_id,
                account_name,
                currency,
                timezone,
                symbol,
                direction,
                status,
                opened_at_utc,
                closed_at_utc,
                opened_volume,
                closed_volume,
                avg_entry_price,
                avg_exit_price,
                realized_gross_pnl,
                commission_total,
                swap_total,
                fee_total,
                realized_net_pnl,
                initial_risk_amount,
                r_multiple,
                strategy_tag,
                emotion_tag,
                mistake_tags,
                rating,
                trading_session,
                open_hour_utc,
                open_day_of_week,
                holding_duration_sec,
                holding_bucket,
                outcome,
                total_cost_abs,
                is_journal_tagged
            FROM vw_gold_trade_fact
            WHERE trading_account_id = ?
            """);

        List<Object> params = new ArrayList<>();
        params.add(accountId);

        if (fromUtc != null) {
            sql.append(" AND COALESCE(closed_at_utc, opened_at_utc) >= ?");
            params.add(LocalDateTime.ofInstant(fromUtc, ZoneOffset.UTC));
        }
        if (toUtc != null) {
            sql.append(" AND COALESCE(closed_at_utc, opened_at_utc) <= ?");
            params.add(LocalDateTime.ofInstant(toUtc, ZoneOffset.UTC));
        }

        sql.append(" ORDER BY COALESCE(closed_at_utc, opened_at_utc) ASC, trade_id ASC");

        return jdbcTemplate.query(sql.toString(), this::mapGoldTradeExportRow, params.toArray());
    }

    private GoldTradeExportRow mapGoldTradeExportRow(ResultSet rs, int rowNum) throws SQLException {
        return new GoldTradeExportRow(
            rs.getString("trade_id"),
            rs.getString("trading_account_id"),
            rs.getString("account_name"),
            rs.getString("currency"),
            rs.getString("timezone"),
            rs.getString("symbol"),
            rs.getString("direction"),
            rs.getString("status"),
            getNullableInstant(rs, "opened_at_utc"),
            getNullableInstant(rs, "closed_at_utc"),
            rs.getBigDecimal("opened_volume"),
            rs.getBigDecimal("closed_volume"),
            rs.getBigDecimal("avg_entry_price"),
            rs.getBigDecimal("avg_exit_price"),
            rs.getBigDecimal("realized_gross_pnl"),
            rs.getBigDecimal("commission_total"),
            rs.getBigDecimal("swap_total"),
            rs.getBigDecimal("fee_total"),
            rs.getBigDecimal("realized_net_pnl"),
            rs.getBigDecimal("initial_risk_amount"),
            rs.getBigDecimal("r_multiple"),
            rs.getString("strategy_tag"),
            rs.getString("emotion_tag"),
            rs.getString("mistake_tags"),
            getNullableInt(rs, "rating"),
            rs.getString("trading_session"),
            getNullableInt(rs, "open_hour_utc"),
            getNullableInt(rs, "open_day_of_week"),
            getNullableLong(rs, "holding_duration_sec"),
            rs.getString("holding_bucket"),
            rs.getString("outcome"),
            rs.getBigDecimal("total_cost_abs"),
            rs.getInt("is_journal_tagged") != 0
        );
    }

    String renderCsv(List<GoldTradeExportRow> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append(CSV_HEADER).append('\n');
        for (GoldTradeExportRow row : rows) {
            sb.append(escapeCsvCell(row.tradeId())).append(',')
                .append(escapeCsvCell(row.tradingAccountId())).append(',')
                .append(escapeCsvCell(sanitizeCsvCell(row.accountName()))).append(',')
                .append(escapeCsvCell(row.currency())).append(',')
                .append(escapeCsvCell(sanitizeCsvCell(row.timezone()))).append(',')
                .append(escapeCsvCell(sanitizeCsvCell(row.symbol()))).append(',')
                .append(escapeCsvCell(row.direction())).append(',')
                .append(escapeCsvCell(row.status())).append(',')
                .append(formatInstant(row.openedAtUtc())).append(',')
                .append(formatInstant(row.closedAtUtc())).append(',')
                .append(formatDecimal(row.openedVolume())).append(',')
                .append(formatDecimal(row.closedVolume())).append(',')
                .append(formatDecimal(row.avgEntryPrice())).append(',')
                .append(formatDecimal(row.avgExitPrice())).append(',')
                .append(formatDecimal(row.realizedGrossPnl())).append(',')
                .append(formatDecimal(row.commissionTotal())).append(',')
                .append(formatDecimal(row.swapTotal())).append(',')
                .append(formatDecimal(row.feeTotal())).append(',')
                .append(formatDecimal(row.realizedNetPnl())).append(',')
                .append(formatDecimal(row.initialRiskAmount())).append(',')
                .append(formatDecimal(row.rMultiple())).append(',')
                .append(escapeCsvCell(sanitizeCsvCell(row.strategyTag()))).append(',')
                .append(escapeCsvCell(sanitizeCsvCell(row.emotionTag()))).append(',')
                .append(escapeCsvCell(sanitizeCsvCell(row.mistakeTags()))).append(',')
                .append(row.rating() != null ? row.rating() : "").append(',')
                .append(escapeCsvCell(row.tradingSession())).append(',')
                .append(row.openHourUtc() != null ? row.openHourUtc() : "").append(',')
                .append(row.openDayOfWeek() != null ? row.openDayOfWeek() : "").append(',')
                .append(row.holdingDurationSec() != null ? row.holdingDurationSec() : "").append(',')
                .append(escapeCsvCell(row.holdingBucket())).append(',')
                .append(escapeCsvCell(row.outcome())).append(',')
                .append(formatDecimal(row.totalCostAbs())).append(',')
                .append(row.journalTagged())
                .append('\n');
        }
        return sb.toString();
    }

    private static boolean startsWithFormulaChar(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        char first = s.charAt(0);
        return first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r';
    }

    private static boolean isWithinRange(Instant ts, Instant fromUtc, Instant toUtc) {
        if (fromUtc == null && toUtc == null) {
            return true;
        }
        if (ts == null) {
            return false;
        }
        if (fromUtc != null && ts.isBefore(fromUtc)) {
            return false;
        }
        return toUtc == null || !ts.isAfter(toUtc);
    }

    private static Instant coalesceTimestamp(Instant first, Instant second) {
        return first != null ? first : second;
    }

    private static String normalizeTag(String tag) {
        if (tag == null || tag.isBlank()) {
            return UNTAGGED;
        }
        return tag.trim();
    }

    private static BigDecimal safeDecimal(BigDecimal value) {
        return value == null ? ZERO : value.setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal clamp(BigDecimal value, BigDecimal min, BigDecimal max) {
        if (value.compareTo(min) < 0) {
            return min;
        }
        if (value.compareTo(max) > 0) {
            return max;
        }
        return value;
    }

    private static void validateInstantRange(Instant fromUtc, Instant toUtc) {
        if (fromUtc != null && toUtc != null && fromUtc.isAfter(toUtc)) {
            throw BusinessException.badRequest("INVALID_DATE_RANGE", "from must be less than or equal to to");
        }
    }

    private static void validateLocalDateRange(LocalDate fromDate, LocalDate toDate) {
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw BusinessException.badRequest("INVALID_DATE_RANGE", "from must be less than or equal to to");
        }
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

    private static Instant getNullableInstant(ResultSet rs, String column) throws SQLException {
        LocalDateTime ldt = rs.getObject(column, LocalDateTime.class);
        return ldt != null ? ldt.toInstant(ZoneOffset.UTC) : null;
    }

    private static Integer getNullableInt(ResultSet rs, String column) throws SQLException {
        Object val = rs.getObject(column);
        if (val == null) {
            return null;
        }
        if (val instanceof Number n) {
            return n.intValue();
        }
        return Integer.valueOf(val.toString());
    }

    private static Long getNullableLong(ResultSet rs, String column) throws SQLException {
        Object val = rs.getObject(column);
        if (val == null) {
            return null;
        }
        if (val instanceof Number n) {
            return n.longValue();
        }
        return Long.valueOf(val.toString());
    }

    private static String formatInstant(Instant instant) {
        return instant != null ? instant.toString() : "";
    }

    private static String formatDecimal(BigDecimal value) {
        return value != null ? value.toPlainString() : "";
    }

    private record HeatmapKey(int dayOfWeek, int hourOfDay) {
    }

    private static final class HeatmapAccumulator {
        private int tradeCount = 0;
        private int winningTrades = 0;
        private BigDecimal netPnl = BigDecimal.ZERO;

        void add(BigDecimal pnl) {
            tradeCount++;
            netPnl = netPnl.add(pnl);
            if (pnl.compareTo(BigDecimal.ZERO) > 0) {
                winningTrades++;
            }
        }
    }

    private static final class SliceAccumulator {
        private int tradeCount = 0;
        private int winningTrades = 0;
        private int losingTrades = 0;
        private int breakevenTrades = 0;
        private BigDecimal netPnl = BigDecimal.ZERO;
        private BigDecimal grossProfit = BigDecimal.ZERO;
        private BigDecimal grossLossAbs = BigDecimal.ZERO;
        private BigDecimal totalVolume = BigDecimal.ZERO;
        private long holdingSumSec = 0L;
        private int holdingCount = 0;

        void add(Trade t) {
            tradeCount++;
            BigDecimal pnl = safeDecimal(t.getRealizedNetPnl());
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

            BigDecimal closedVol = safeDecimal(t.getClosedVolume());
            BigDecimal openedVol = safeDecimal(t.getOpenedVolume());
            BigDecimal vol = closedVol.compareTo(BigDecimal.ZERO) > 0 ? closedVol : openedVol;
            totalVolume = totalVolume.add(vol);

            if (t.getOpenedAtUtc() != null && t.getClosedAtUtc() != null) {
                long sec = Math.max(0L, Duration.between(t.getOpenedAtUtc(), t.getClosedAtUtc()).getSeconds());
                holdingSumSec += sec;
                holdingCount++;
            }
        }

        DimensionSliceResponse toResponse(String key) {
            BigDecimal scaledNet = netPnl.setScale(4, RoundingMode.HALF_UP);
            BigDecimal scaledGrossProfit = grossProfit.setScale(4, RoundingMode.HALF_UP);
            BigDecimal scaledGrossLossAbs = grossLossAbs.setScale(4, RoundingMode.HALF_UP);
            BigDecimal scaledVolume = totalVolume.setScale(4, RoundingMode.HALF_UP);

            BigDecimal winRatePct = tradeCount == 0
                ? ZERO
                : BigDecimal.valueOf(winningTrades)
                    .multiply(HUNDRED)
                    .divide(BigDecimal.valueOf(tradeCount), 4, RoundingMode.HALF_UP);

            BigDecimal profitFactor = scaledGrossLossAbs.compareTo(BigDecimal.ZERO) > 0
                ? scaledGrossProfit.divide(scaledGrossLossAbs, 4, RoundingMode.HALF_UP)
                : null;

            BigDecimal expectancy = tradeCount == 0
                ? ZERO
                : scaledNet.divide(BigDecimal.valueOf(tradeCount), 4, RoundingMode.HALF_UP);

            long avgHoldingSeconds = holdingCount == 0
                ? 0L
                : BigDecimal.valueOf(holdingSumSec)
                    .divide(BigDecimal.valueOf(holdingCount), 0, RoundingMode.HALF_UP)
                    .longValue();

            return new DimensionSliceResponse(
                key,
                tradeCount,
                winningTrades,
                losingTrades,
                breakevenTrades,
                winRatePct,
                scaledNet,
                scaledGrossProfit,
                scaledGrossLossAbs,
                profitFactor,
                expectancy,
                scaledVolume,
                avgHoldingSeconds
            );
        }
    }
}
