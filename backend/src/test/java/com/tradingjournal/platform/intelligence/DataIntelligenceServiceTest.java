package com.tradingjournal.platform.intelligence;

import com.tradingjournal.platform.intelligence.dto.QuantMetricsResponse;
import com.tradingjournal.platform.trade.Trade;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DataIntelligenceServiceTest {

    private DataIntelligenceService dataIntelligenceService;
    private BehavioralAnomalyDetector anomalyDetector;

    @BeforeEach
    void setUp() {
        anomalyDetector = new BehavioralAnomalyDetector();
        dataIntelligenceService = new DataIntelligenceService(
            null, null, null, null, anomalyDetector, null
        );
    }

    @Test
    void computeQuantMetricsComputesExactBigDecimalSharpeSortinoKellyPayoffRecoveryAndCostDrag() {
        List<Trade> trades = List.of(
            closedTrade("t1", "XAUUSD", "2026-11-26T08:00:00Z", "2026-11-26T08:10:00Z", "0.2000", "200.0000", "-2.0000", "-0.5000", "-0.5000"),
            closedTrade("t2", "XAUUSD", "2026-11-26T09:00:00Z", "2026-11-26T09:30:00Z", "0.2000", "-100.0000", "-2.0000", "0.0000", "0.0000"),
            closedTrade("t3", "EURUSD", "2026-11-26T12:00:00Z", "2026-11-26T13:00:00Z", "0.3000", "300.0000", "-3.0000", "-1.0000", "0.0000"),
            closedTrade("t4", "EURUSD", "2026-11-26T14:00:00Z", "2026-11-26T14:20:00Z", "0.1000", "-100.0000", "-1.0000", "0.0000", "0.0000")
        );

        QuantMetricsResponse q = dataIntelligenceService.computeQuantMetrics(trades);

        assertThat(q.closedTradeCount()).isEqualTo(4);
        assertThat(q.netPnl()).isEqualByComparingTo("300.0000");
        assertThat(q.grossProfit()).isEqualByComparingTo("500.0000");
        assertThat(q.grossLossAbs()).isEqualByComparingTo("200.0000");
        assertThat(q.winRatePct()).isEqualByComparingTo("50.0000");
        assertThat(q.profitFactor()).isEqualByComparingTo("2.5000");
        assertThat(q.payoffRatio()).isEqualByComparingTo("2.5000");
        assertThat(q.expectancy()).isEqualByComparingTo("75.0000");
        assertThat(q.kellyFractionPct()).isEqualByComparingTo("30.0000");
        assertThat(q.halfKellyFractionPct()).isEqualByComparingTo("15.0000");
        // mean = 75, sampleVariance = 42500, stdDev = 206.15528128 -> Sharpe = 0.3638
        assertThat(q.tradeSharpeRatio()).isEqualByComparingTo("0.3638");
        // sumDownsideSq = 20000, n = 4, downsideVariance = 5000, downsideDev = 70.71067812 -> Sortino = 1.0607
        assertThat(q.tradeSortinoRatio()).isEqualByComparingTo("1.0607");
        // cumPnl: 200 -> 100 (dd 100) -> 400 -> 300 (dd 100) => maxDD = 100, recovery = 300 / 100 = 3.0000
        assertThat(q.recoveryFactor()).isEqualByComparingTo("3.0000");
        // totalCostAbs = 10.0000, costDragPct = 10 / 500 * 100 = 2.0000
        assertThat(q.totalCostAbs()).isEqualByComparingTo("10.0000");
        assertThat(q.costDragPct()).isEqualByComparingTo("2.0000");
        assertThat(q.maxWinStreak()).isEqualTo(1);
        assertThat(q.maxLossStreak()).isEqualTo(1);
        // (600 + 1800 + 3600 + 1200) / 4 = 1800
        assertThat(q.avgHoldingSeconds()).isEqualTo(1800L);
    }

    @Test
    void computeQuantMetricsHandlesEmptyInputStreaksAndNegativeKellyClamping() {
        QuantMetricsResponse empty = dataIntelligenceService.computeQuantMetrics(List.of());
        assertThat(empty.closedTradeCount()).isZero();
        assertThat(empty.netPnl()).isEqualByComparingTo("0.0000");
        assertThat(empty.profitFactor()).isNull();
        assertThat(empty.payoffRatio()).isNull();
        assertThat(empty.kellyFractionPct()).isNull();
        assertThat(empty.halfKellyFractionPct()).isNull();
        assertThat(empty.tradeSharpeRatio()).isNull();
        assertThat(empty.tradeSortinoRatio()).isNull();
        assertThat(empty.recoveryFactor()).isNull();
        assertThat(empty.costDragPct()).isNull();

        // 1 small win (+10) and 3 large losses (-100 each):
        // W = 0.25, R = 10 / 100 = 0.10 => raw Kelly = (0.25 - 0.75 / 0.10) * 100 = -725% -> clamped to -100.0000%
        List<Trade> losingTrades = List.of(
            closedTrade("l1", "EURUSD", "2026-11-26T08:00:00Z", "2026-11-26T08:05:00Z", "0.10", "10.0000", "0", "0", "0"),
            closedTrade("l2", "EURUSD", "2026-11-26T09:00:00Z", "2026-11-26T09:05:00Z", "0.10", "-100.0000", "0", "0", "0"),
            closedTrade("l3", "EURUSD", "2026-11-26T10:00:00Z", "2026-11-26T10:05:00Z", "0.10", "-100.0000", "0", "0", "0"),
            closedTrade("l4", "EURUSD", "2026-11-26T11:00:00Z", "2026-11-26T11:05:00Z", "0.10", "-100.0000", "0", "0", "0")
        );
        QuantMetricsResponse q = dataIntelligenceService.computeQuantMetrics(losingTrades);
        assertThat(q.payoffRatio()).isEqualByComparingTo("0.1000");
        assertThat(q.kellyFractionPct()).isEqualByComparingTo("-100.0000");
        assertThat(q.halfKellyFractionPct()).isEqualByComparingTo("-50.0000");
        assertThat(q.maxWinStreak()).isEqualTo(1);
        assertThat(q.maxLossStreak()).isEqualTo(3);
    }

    @Test
    void classifySessionAndHoldingBucketCoverAllBoundaries() {
        assertThat(DataIntelligenceService.classifySession(Instant.parse("2026-11-26T00:00:00Z"))).isEqualTo("ASIA");
        assertThat(DataIntelligenceService.classifySession(Instant.parse("2026-11-26T06:59:59Z"))).isEqualTo("ASIA");
        assertThat(DataIntelligenceService.classifySession(Instant.parse("2026-11-26T07:00:00Z"))).isEqualTo("LONDON");
        assertThat(DataIntelligenceService.classifySession(Instant.parse("2026-11-26T11:59:59Z"))).isEqualTo("LONDON");
        assertThat(DataIntelligenceService.classifySession(Instant.parse("2026-11-26T12:00:00Z"))).isEqualTo("LONDON_NY_OVERLAP");
        assertThat(DataIntelligenceService.classifySession(Instant.parse("2026-11-26T15:59:59Z"))).isEqualTo("LONDON_NY_OVERLAP");
        assertThat(DataIntelligenceService.classifySession(Instant.parse("2026-11-26T16:00:00Z"))).isEqualTo("NEW_YORK");
        assertThat(DataIntelligenceService.classifySession(Instant.parse("2026-11-26T20:59:59Z"))).isEqualTo("NEW_YORK");
        assertThat(DataIntelligenceService.classifySession(Instant.parse("2026-11-26T21:00:00Z"))).isEqualTo("OFF_HOURS");
        assertThat(DataIntelligenceService.classifySession(Instant.parse("2026-11-26T23:59:59Z"))).isEqualTo("OFF_HOURS");
        assertThat(DataIntelligenceService.classifySession(null)).isEqualTo("OFF_HOURS");

        Instant base = Instant.parse("2026-11-26T08:00:00Z");
        assertThat(DataIntelligenceService.classifyHoldingBucket(base, base.plusSeconds(899))).isEqualTo("SCALP_LT_15M");
        assertThat(DataIntelligenceService.classifyHoldingBucket(base, base.plusSeconds(900))).isEqualTo("INTRADAY_15M_2H");
        assertThat(DataIntelligenceService.classifyHoldingBucket(base, base.plusSeconds(7199))).isEqualTo("INTRADAY_15M_2H");
        assertThat(DataIntelligenceService.classifyHoldingBucket(base, base.plusSeconds(7200))).isEqualTo("SESSION_2H_24H");
        assertThat(DataIntelligenceService.classifyHoldingBucket(base, base.plusSeconds(86399))).isEqualTo("SESSION_2H_24H");
        assertThat(DataIntelligenceService.classifyHoldingBucket(base, base.plusSeconds(86400))).isEqualTo("SWING_GT_24H");
        assertThat(DataIntelligenceService.classifyHoldingBucket(base, null)).isEqualTo("UNKNOWN");
    }

    @Test
    void behavioralAnomalyDetectorFlagsRevengeTradingWithin15MinutesAfterLossOnly() {
        List<Trade> trades = List.of(
            // Initial loss closes at 08:00:00Z
            closedTrade("r1", "XAUUSD", "2026-11-26T07:45:00Z", "2026-11-26T08:00:00Z", "0.10", "-50.0000", "0", "0", "0"),
            // Opened 10 min after r1 loss -> REVENGE
            closedTrade("r2", "XAUUSD", "2026-11-26T08:10:00Z", "2026-11-26T08:20:00Z", "0.10", "-20.0000", "0", "0", "0"),
            // Opened exactly 15 min after r2 loss -> REVENGE
            closedTrade("r3", "XAUUSD", "2026-11-26T08:35:00Z", "2026-11-26T08:40:00Z", "0.10", "-10.0000", "0", "0", "0"),
            // Opened 15m 1s after r3 loss -> NOT revenge
            closedTrade("r4", "XAUUSD", "2026-11-26T08:55:01Z", "2026-11-26T09:00:00Z", "0.10", "100.0000", "0", "0", "0"),
            // Opened 5m after r4 WIN -> NOT revenge
            closedTrade("r5", "XAUUSD", "2026-11-26T09:05:00Z", "2026-11-26T09:15:00Z", "0.10", "30.0000", "0", "0", "0")
        );

        BehavioralAnomalyDetector.AnomalyAnalysis analysis = anomalyDetector.analyze(trades, ZoneOffset.UTC);

        assertThat(analysis.revengeTradeIds()).containsExactlyInAnyOrder("r2", "r3");
        assertThat(analysis.summary().revengeTradeCount()).isEqualTo(2);
        assertThat(analysis.summary().revengeNetPnl()).isEqualByComparingTo("-30.0000");
        assertThat(analysis.summary().nonRevengeNetPnl()).isEqualByComparingTo("80.0000");
        assertThat(analysis.summary().flaggedSamples())
            .filteredOn(s -> "REVENGE_TRADE".equals(s.anomalyType()))
            .extracting(s -> s.tradeId() + ":" + s.metricValue().toPlainString())
            .containsExactly("r3:15.00", "r2:10.00");
    }

    @Test
    void behavioralAnomalyDetectorFlagsLotSizeSpikeWhenZScoreAtLeastTwo() {
        // 5 baseline 0.10 lots + 1 spike 1.00 lot on XAUUSD => mean=0.25, sampleStdDev=0.36742346, z=2.0412 >= 2.0
        List<Trade> trades = List.of(
            closedTrade("s1", "XAUUSD", "2026-11-20T08:00:00Z", "2026-11-20T08:30:00Z", "0.1000", "10.0000", "0", "0", "0"),
            closedTrade("s2", "XAUUSD", "2026-11-21T08:00:00Z", "2026-11-21T08:30:00Z", "0.1000", "10.0000", "0", "0", "0"),
            closedTrade("s3", "XAUUSD", "2026-11-22T08:00:00Z", "2026-11-22T08:30:00Z", "0.1000", "10.0000", "0", "0", "0"),
            closedTrade("s4", "XAUUSD", "2026-11-23T08:00:00Z", "2026-11-23T08:30:00Z", "0.1000", "10.0000", "0", "0", "0"),
            closedTrade("s5", "XAUUSD", "2026-11-24T08:00:00Z", "2026-11-24T08:30:00Z", "0.1000", "10.0000", "0", "0", "0"),
            closedTrade("s6", "XAUUSD", "2026-11-25T08:00:00Z", "2026-11-25T08:30:00Z", "1.0000", "-250.0000", "0", "0", "0")
        );

        BehavioralAnomalyDetector.AnomalyAnalysis analysis = anomalyDetector.analyze(trades, ZoneOffset.UTC);

        assertThat(analysis.lotSpikeZScores()).containsOnlyKeys("s6");
        assertThat(analysis.lotSpikeZScores().get("s6")).isEqualByComparingTo("2.0412");
        assertThat(analysis.summary().lotSpikeCount()).isEqualTo(1);
        assertThat(analysis.summary().lotSpikeNetPnl()).isEqualByComparingTo("-250.0000");
    }

    @Test
    void behavioralAnomalyDetectorFlagsOvertradingDaysInAccountTimezone() {
        ZoneId bangkok = ZoneId.of("Asia/Bangkok");
        // Day 2026-11-24 ICT: 1 trade
        // Day 2026-11-25 ICT: 2 trades
        // Day 2026-11-26 ICT: 5 trades (including 2026-11-25T18:00:00Z = 2026-11-26 01:00 ICT)
        // Median of [1, 2, 5] = 2.00; threshold = max(4, 2*2) = 4 => 5 > 4 flags 2026-11-26
        List<Trade> trades = List.of(
            closedTrade("o1", "EURUSD", "2026-11-24T02:00:00Z", "2026-11-24T03:00:00Z", "0.10", "25.0000", "0", "0", "0"),
            closedTrade("o2", "EURUSD", "2026-11-25T02:00:00Z", "2026-11-25T03:00:00Z", "0.10", "20.0000", "0", "0", "0"),
            closedTrade("o3", "EURUSD", "2026-11-25T05:00:00Z", "2026-11-25T06:00:00Z", "0.10", "15.0000", "0", "0", "0"),
            // 5 trades on 2026-11-26 Asia/Bangkok:
            closedTrade("o4", "EURUSD", "2026-11-25T17:30:00Z", "2026-11-25T18:00:00Z", "0.10", "-10.0000", "0", "0", "0"),
            closedTrade("o5", "EURUSD", "2026-11-25T20:00:00Z", "2026-11-25T21:00:00Z", "0.10", "-15.0000", "0", "0", "0"),
            closedTrade("o6", "EURUSD", "2026-11-26T01:00:00Z", "2026-11-26T02:00:00Z", "0.10", "5.0000", "0", "0", "0"),
            closedTrade("o7", "EURUSD", "2026-11-26T04:00:00Z", "2026-11-26T05:00:00Z", "0.10", "-20.0000", "0", "0", "0"),
            closedTrade("o8", "EURUSD", "2026-11-26T08:00:00Z", "2026-11-26T09:00:00Z", "0.10", "-10.0000", "0", "0", "0")
        );

        BehavioralAnomalyDetector.AnomalyAnalysis analysis = anomalyDetector.analyze(trades, bangkok);

        assertThat(analysis.overtradingDates()).containsExactly(LocalDate.of(2026, 11, 26));
        assertThat(analysis.summary().overtradingDayCount()).isEqualTo(1);
        assertThat(analysis.summary().medianDailyTrades()).isEqualByComparingTo("2.00");
        assertThat(analysis.summary().overtradingNetPnl()).isEqualByComparingTo("-50.0000");
    }

    @Test
    void sanitizeCsvCellNeutralizesFormulaInjectionAndEscapesRfc4180() {
        assertThat(DataIntelligenceService.sanitizeCsvCell("=CMD|' /C calc'!A0")).isEqualTo("'=CMD|' /C calc'!A0");
        assertThat(DataIntelligenceService.sanitizeCsvCell("+SUM(A1:A2)")).isEqualTo("'+SUM(A1:A2)");
        assertThat(DataIntelligenceService.sanitizeCsvCell("-100+20")).isEqualTo("'-100+20");
        assertThat(DataIntelligenceService.sanitizeCsvCell("@HYPERLINK(\"http://evil\")")).isEqualTo("'@HYPERLINK(\"http://evil\")");
        assertThat(DataIntelligenceService.sanitizeCsvCell("\t=1+1")).isEqualTo("'\t=1+1");
        assertThat(DataIntelligenceService.sanitizeCsvCell("\r=1+1")).isEqualTo("'\r=1+1");
        assertThat(DataIntelligenceService.sanitizeCsvCell("  =1+1")).isEqualTo("'  =1+1");

        assertThat(DataIntelligenceService.sanitizeCsvCell("London Breakout")).isEqualTo("London Breakout");
        assertThat(DataIntelligenceService.sanitizeCsvCell("")).isEqualTo("");
        assertThat(DataIntelligenceService.sanitizeCsvCell(null)).isEqualTo("");

        assertThat(DataIntelligenceService.escapeCsvCell("a,b")).isEqualTo("\"a,b\"");
        assertThat(DataIntelligenceService.escapeCsvCell("quote \"here\"")).isEqualTo("\"quote \"\"here\"\"\"");
        assertThat(DataIntelligenceService.escapeCsvCell("line1\nline2")).isEqualTo("\"line1\nline2\"");
        assertThat(DataIntelligenceService.escapeCsvCell("plain")).isEqualTo("plain");
    }

    private Trade closedTrade(
        String id,
        String symbol,
        String openedAt,
        String closedAt,
        String volume,
        String netPnl,
        String commission,
        String swap,
        String fee
    ) {
        BigDecimal vol = new BigDecimal(volume);
        return Trade.builder()
            .id(id)
            .symbol(symbol)
            .direction(Trade.Direction.LONG)
            .status(Trade.Status.CLOSED)
            .openedAtUtc(Instant.parse(openedAt))
            .closedAtUtc(Instant.parse(closedAt))
            .openedVolume(vol)
            .closedVolume(vol)
            .remainingVolume(BigDecimal.ZERO)
            .realizedGrossPnl(new BigDecimal(netPnl))
            .commissionTotal(new BigDecimal(commission))
            .swapTotal(new BigDecimal(swap))
            .feeTotal(new BigDecimal(fee))
            .realizedNetPnl(new BigDecimal(netPnl))
            .build();
    }
}
