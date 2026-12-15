package com.tradingjournal.platform.intelligence;

import com.tradingjournal.platform.intelligence.dto.AnomalySummaryResponse;
import com.tradingjournal.platform.intelligence.dto.FlaggedTradeSampleResponse;
import com.tradingjournal.platform.trade.Trade;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class BehavioralAnomalyDetector {

    private static final int SCALE_MONEY = 4;
    private static final int SCALE_ZSCORE = 4;
    private static final int SCALE_METRIC = 2;
    private static final int MIN_SAMPLE_SIZE_FOR_LOT_SPIKE = 6;
    private static final long REVENGE_WINDOW_MILLIS = Duration.ofMinutes(15).toMillis();
    private static final BigDecimal MILLIS_PER_MINUTE = BigDecimal.valueOf(60_000L);
    private static final BigDecimal LOT_SPIKE_Z_THRESHOLD = new BigDecimal("2.0000");
    private static final BigDecimal OVERTRADING_MIN_FLOOR = BigDecimal.valueOf(4);
    private static final BigDecimal TWO = BigDecimal.valueOf(2);
    private static final BigDecimal ZERO_4 = BigDecimal.ZERO.setScale(SCALE_MONEY, RoundingMode.HALF_UP);
    private static final BigDecimal ZERO_2 = BigDecimal.ZERO.setScale(SCALE_METRIC, RoundingMode.HALF_UP);
    private static final int MAX_FLAGGED_SAMPLES = 25;

    public record AnomalyAnalysis(
        Set<String> revengeTradeIds,
        Map<String, BigDecimal> lotSpikeZScores,
        Set<LocalDate> overtradingDates,
        AnomalySummaryResponse summary
    ) {
    }

    private record VolumeStats(BigDecimal mean, BigDecimal stdDev) {
    }

    public AnomalyAnalysis analyze(List<Trade> closedTradesChronological, ZoneId accountZone) {
        return analyze(closedTradesChronological, accountZone, null, null);
    }

    public AnomalyAnalysis analyze(
        List<Trade> closedTradesChronological,
        ZoneId accountZone,
        Instant fromUtc,
        Instant toUtc
    ) {
        if (closedTradesChronological == null || closedTradesChronological.isEmpty()) {
            AnomalySummaryResponse emptySummary = new AnomalySummaryResponse(
                0,
                ZERO_4,
                ZERO_4,
                0,
                ZERO_4,
                0,
                ZERO_4,
                ZERO_2,
                List.of()
            );
            return new AnomalyAnalysis(
                Collections.emptySet(),
                Collections.emptyMap(),
                Collections.emptySet(),
                emptySummary
            );
        }

        ZoneId zone = accountZone != null ? accountZone : ZoneOffset.UTC;

        List<Trade> sorted = new ArrayList<>(closedTradesChronological);
        sorted.sort(
            Comparator.comparing(
                this::coalesceOpenOrClose,
                Comparator.nullsLast(Comparator.naturalOrder())
            ).thenComparing(
                Trade::getId,
                Comparator.nullsLast(Comparator.naturalOrder())
            )
        );

        List<Trade> closedSorted = new ArrayList<>();
        for (Trade t : sorted) {
            if (t.getClosedAtUtc() != null) {
                closedSorted.add(t);
            }
        }
        closedSorted.sort(
            Comparator.comparing(Trade::getClosedAtUtc)
                .thenComparing(Trade::getOpenedAtUtc, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Trade::getId, Comparator.nullsLast(Comparator.naturalOrder()))
        );

        Set<String> revengeTradeIds = new LinkedHashSet<>();
        Set<Trade> revengeTrades = Collections.newSetFromMap(new IdentityHashMap<>());
        List<FlaggedTradeSampleResponse> flaggedSamples = new ArrayList<>();

        // 1. Revenge trading detection (predecessors over full history, O(N) advancing cursor)
        int closedCursor = 0;
        int closedCount = closedSorted.size();
        for (Trade current : sorted) {
            Instant currentOpenedAt = current.getOpenedAtUtc();
            if (currentOpenedAt == null) {
                continue;
            }
            while (closedCursor < closedCount
                && !closedSorted.get(closedCursor).getClosedAtUtc().isAfter(currentOpenedAt)) {
                closedCursor++;
            }
            if (!isInWindow(current, fromUtc, toUtc)) {
                continue;
            }
            Trade prevClosed = null;
            for (int j = closedCursor - 1; j >= 0; j--) {
                Trade candidate = closedSorted.get(j);
                if (!isSameTrade(candidate, current)) {
                    prevClosed = candidate;
                    break;
                }
            }
            if (prevClosed == null) {
                continue;
            }
            BigDecimal prevNetPnl = safeMoney(prevClosed.getRealizedNetPnl());
            if (prevNetPnl.compareTo(BigDecimal.ZERO) < 0) {
                Duration elapsed = Duration.between(prevClosed.getClosedAtUtc(), currentOpenedAt);
                long elapsedMillis = elapsed.toMillis();
                if (elapsedMillis >= 0L && elapsedMillis <= REVENGE_WINDOW_MILLIS) {
                    BigDecimal minutesElapsed = BigDecimal.valueOf(elapsedMillis)
                        .divide(MILLIS_PER_MINUTE, SCALE_METRIC, RoundingMode.HALF_UP);
                    revengeTrades.add(current);
                    if (current.getId() != null) {
                        revengeTradeIds.add(current.getId());
                    }
                    flaggedSamples.add(buildSample(
                        current,
                        "REVENGE_TRADE",
                        minutesElapsed,
                        "Opened " + minutesElapsed.toPlainString() + " min after losing trade"
                    ));
                }
            }
        }

        // 2. Lot-size spike detection (baselines over full history, flagging scoped to [fromUtc, toUtc])
        Map<String, List<BigDecimal>> volumesBySymbol = new HashMap<>();
        List<BigDecimal> allVolumes = new ArrayList<>();
        for (Trade t : sorted) {
            if (t.getOpenedVolume() != null) {
                allVolumes.add(t.getOpenedVolume());
                if (t.getSymbol() != null) {
                    volumesBySymbol.computeIfAbsent(t.getSymbol(), k -> new ArrayList<>()).add(t.getOpenedVolume());
                }
            }
        }

        Map<String, VolumeStats> symbolStats = new HashMap<>();
        for (Map.Entry<String, List<BigDecimal>> entry : volumesBySymbol.entrySet()) {
            if (entry.getValue().size() >= MIN_SAMPLE_SIZE_FOR_LOT_SPIKE) {
                symbolStats.put(entry.getKey(), computeSampleStats(entry.getValue()));
            }
        }
        VolumeStats globalStats = allVolumes.size() >= MIN_SAMPLE_SIZE_FOR_LOT_SPIKE
            ? computeSampleStats(allVolumes)
            : null;

        Map<String, BigDecimal> lotSpikeZScores = new LinkedHashMap<>();
        Set<Trade> lotSpikeTrades = Collections.newSetFromMap(new IdentityHashMap<>());

        for (Trade current : sorted) {
            if (!isInWindow(current, fromUtc, toUtc)) {
                continue;
            }
            BigDecimal vol = current.getOpenedVolume();
            if (vol == null) {
                continue;
            }
            VolumeStats stats = current.getSymbol() != null ? symbolStats.get(current.getSymbol()) : null;
            if (stats == null) {
                stats = globalStats;
            }
            if (stats == null || stats.stdDev().compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            BigDecimal zScore = vol.subtract(stats.mean())
                .divide(stats.stdDev(), SCALE_ZSCORE, RoundingMode.HALF_UP);
            if (zScore.compareTo(LOT_SPIKE_Z_THRESHOLD) >= 0) {
                lotSpikeTrades.add(current);
                if (current.getId() != null) {
                    lotSpikeZScores.put(current.getId(), zScore);
                }
                flaggedSamples.add(buildSample(
                    current,
                    "LOT_SPIKE",
                    zScore,
                    "Opened volume " + vol.stripTrailingZeros().toPlainString()
                        + " is " + zScore.toPlainString() + " SD above baseline"
                ));
            }
        }

        // 3. Overtrading days detection (median & threshold over full history, scoped to [fromUtc, toUtc])
        Map<LocalDate, List<Trade>> tradesByLocalDate = new LinkedHashMap<>();
        for (Trade t : sorted) {
            Instant refInstant = t.getClosedAtUtc() != null ? t.getClosedAtUtc() : t.getOpenedAtUtc();
            if (refInstant != null) {
                LocalDate localDate = refInstant.atZone(zone).toLocalDate();
                tradesByLocalDate.computeIfAbsent(localDate, k -> new ArrayList<>()).add(t);
            }
        }

        BigDecimal medianDailyTrades = computeMedianDailyTrades(tradesByLocalDate);
        BigDecimal overtradingThreshold = OVERTRADING_MIN_FLOOR.max(medianDailyTrades.multiply(TWO));

        Set<LocalDate> overtradingDates = new LinkedHashSet<>();
        BigDecimal overtradingNetPnl = BigDecimal.ZERO;

        for (Map.Entry<LocalDate, List<Trade>> entry : tradesByLocalDate.entrySet()) {
            int dayCount = entry.getValue().size();
            if (BigDecimal.valueOf(dayCount).compareTo(overtradingThreshold) > 0) {
                List<Trade> inWindowDayTrades = new ArrayList<>();
                for (Trade t : entry.getValue()) {
                    if (isInWindow(t, fromUtc, toUtc)) {
                        inWindowDayTrades.add(t);
                    }
                }
                if (inWindowDayTrades.isEmpty()) {
                    continue;
                }
                overtradingDates.add(entry.getKey());
                Trade latestOfDay = null;
                for (Trade t : inWindowDayTrades) {
                    overtradingNetPnl = overtradingNetPnl.add(safeMoney(t.getRealizedNetPnl()));
                    if (latestOfDay == null || isAfterByClose(t, latestOfDay)) {
                        latestOfDay = t;
                    }
                }
                if (latestOfDay != null) {
                    flaggedSamples.add(buildSample(
                        latestOfDay,
                        "OVERTRADING_DAY",
                        BigDecimal.valueOf(dayCount).setScale(SCALE_METRIC, RoundingMode.HALF_UP),
                        "Day " + entry.getKey() + " had " + dayCount
                            + " trades (threshold > " + overtradingThreshold.stripTrailingZeros().toPlainString() + ")"
                    ));
                }
            }
        }

        // Aggregate PnLs over in-window trades
        BigDecimal revengeNetPnl = BigDecimal.ZERO;
        BigDecimal nonRevengeNetPnl = BigDecimal.ZERO;
        BigDecimal lotSpikeNetPnl = BigDecimal.ZERO;

        for (Trade t : sorted) {
            if (!isInWindow(t, fromUtc, toUtc)) {
                continue;
            }
            BigDecimal pnl = safeMoney(t.getRealizedNetPnl());
            if (revengeTrades.contains(t)) {
                revengeNetPnl = revengeNetPnl.add(pnl);
            } else {
                nonRevengeNetPnl = nonRevengeNetPnl.add(pnl);
            }
            if (lotSpikeTrades.contains(t)) {
                lotSpikeNetPnl = lotSpikeNetPnl.add(pnl);
            }
        }

        flaggedSamples.sort(
            Comparator.comparing(
                FlaggedTradeSampleResponse::closedAtUtc,
                Comparator.nullsLast(Comparator.reverseOrder())
            ).thenComparing(
                FlaggedTradeSampleResponse::openedAtUtc,
                Comparator.nullsLast(Comparator.reverseOrder())
            ).thenComparing(
                FlaggedTradeSampleResponse::tradeId,
                Comparator.nullsLast(Comparator.naturalOrder())
            ).thenComparing(
                FlaggedTradeSampleResponse::anomalyType,
                Comparator.nullsLast(Comparator.naturalOrder())
            )
        );
        List<FlaggedTradeSampleResponse> topSamples = flaggedSamples.size() > MAX_FLAGGED_SAMPLES
            ? List.copyOf(flaggedSamples.subList(0, MAX_FLAGGED_SAMPLES))
            : List.copyOf(flaggedSamples);

        AnomalySummaryResponse summary = new AnomalySummaryResponse(
            revengeTrades.size(),
            revengeNetPnl.setScale(SCALE_MONEY, RoundingMode.HALF_UP),
            nonRevengeNetPnl.setScale(SCALE_MONEY, RoundingMode.HALF_UP),
            lotSpikeTrades.size(),
            lotSpikeNetPnl.setScale(SCALE_MONEY, RoundingMode.HALF_UP),
            overtradingDates.size(),
            overtradingNetPnl.setScale(SCALE_MONEY, RoundingMode.HALF_UP),
            medianDailyTrades,
            topSamples
        );

        return new AnomalyAnalysis(
            Collections.unmodifiableSet(revengeTradeIds),
            Collections.unmodifiableMap(lotSpikeZScores),
            Collections.unmodifiableSet(overtradingDates),
            summary
        );
    }

    private Instant coalesceOpenOrClose(Trade trade) {
        return trade.getOpenedAtUtc() != null ? trade.getOpenedAtUtc() : trade.getClosedAtUtc();
    }

    private static boolean isSameTrade(Trade a, Trade b) {
        return a == b || (a.getId() != null && a.getId().equals(b.getId()));
    }

    private static boolean isInWindow(Trade trade, Instant fromUtc, Instant toUtc) {
        if (fromUtc == null && toUtc == null) {
            return true;
        }
        Instant ref = trade.getClosedAtUtc() != null ? trade.getClosedAtUtc() : trade.getOpenedAtUtc();
        if (ref == null) {
            return false;
        }
        if (fromUtc != null && ref.isBefore(fromUtc)) {
            return false;
        }
        return toUtc == null || !ref.isAfter(toUtc);
    }

    private VolumeStats computeSampleStats(List<BigDecimal> values) {
        int n = values.size();
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal v : values) {
            sum = sum.add(v);
        }
        BigDecimal mean = sum.divide(BigDecimal.valueOf(n), 8, RoundingMode.HALF_UP);

        BigDecimal sumSqDiff = BigDecimal.ZERO;
        for (BigDecimal v : values) {
            BigDecimal diff = v.subtract(mean);
            sumSqDiff = sumSqDiff.add(diff.multiply(diff));
        }
        BigDecimal variance = sumSqDiff.divide(BigDecimal.valueOf(n - 1), 12, RoundingMode.HALF_UP);
        BigDecimal stdDev = variance.compareTo(BigDecimal.ZERO) > 0
            ? variance.sqrt(MathContext.DECIMAL64)
            : BigDecimal.ZERO;
        return new VolumeStats(mean, stdDev);
    }

    private BigDecimal computeMedianDailyTrades(Map<LocalDate, List<Trade>> tradesByLocalDate) {
        if (tradesByLocalDate.isEmpty()) {
            return ZERO_2;
        }
        List<Integer> counts = new ArrayList<>(tradesByLocalDate.size());
        for (List<Trade> list : tradesByLocalDate.values()) {
            counts.add(list.size());
        }
        Collections.sort(counts);
        int size = counts.size();
        if (size % 2 == 1) {
            return BigDecimal.valueOf(counts.get(size / 2)).setScale(SCALE_METRIC, RoundingMode.HALF_UP);
        }
        int midSum = counts.get((size / 2) - 1) + counts.get(size / 2);
        return BigDecimal.valueOf(midSum).divide(TWO, SCALE_METRIC, RoundingMode.HALF_UP);
    }

    private boolean isAfterByClose(Trade candidate, Trade currentLatest) {
        Instant c = candidate.getClosedAtUtc() != null ? candidate.getClosedAtUtc() : candidate.getOpenedAtUtc();
        Instant l = currentLatest.getClosedAtUtc() != null ? currentLatest.getClosedAtUtc() : currentLatest.getOpenedAtUtc();
        if (c == null) {
            return false;
        }
        if (l == null) {
            return true;
        }
        return c.isAfter(l);
    }

    private FlaggedTradeSampleResponse buildSample(
        Trade trade,
        String anomalyType,
        BigDecimal metricValue,
        String reason
    ) {
        return new FlaggedTradeSampleResponse(
            trade.getId(),
            trade.getSymbol(),
            trade.getDirection() != null ? trade.getDirection().name() : null,
            trade.getOpenedAtUtc(),
            trade.getClosedAtUtc(),
            trade.getOpenedVolume(),
            safeMoney(trade.getRealizedNetPnl()).setScale(SCALE_MONEY, RoundingMode.HALF_UP),
            anomalyType,
            metricValue,
            reason
        );
    }

    private BigDecimal safeMoney(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }
}
