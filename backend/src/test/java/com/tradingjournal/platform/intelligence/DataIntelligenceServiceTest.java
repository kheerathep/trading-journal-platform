package com.tradingjournal.platform.intelligence;

import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.common.exception.BusinessException;
import com.tradingjournal.platform.intelligence.dto.DataIntelligenceOverviewResponse;
import com.tradingjournal.platform.intelligence.dto.DataQualityReportResponse;
import com.tradingjournal.platform.intelligence.dto.GoldTradeExportRow;
import com.tradingjournal.platform.intelligence.dto.QuantMetricsResponse;
import com.tradingjournal.platform.trade.Trade;
import com.tradingjournal.platform.trade.TradeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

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

    @Test
    void computeQuantMetricsKellyUsesDecisiveTradesWithBreakevensAndUnroundedPayoff() {
        // 1 win (+200), 1 loss (-100), 2 breakevens (0):
        // decisive = 2, winProb = 0.5, lossProb = 0.5, payoffRatio = 2.0
        // Kelly = (0.5 - 0.5 / 2.0) * 100 = +25.0000%, Half-Kelly = +12.5000%
        List<Trade> withBreakevens = List.of(
            closedTrade("b1", "XAUUSD", "2026-11-26T08:00:00Z", "2026-11-26T08:10:00Z", "0.10", "200.0000", "0", "0", "0"),
            closedTrade("b2", "XAUUSD", "2026-11-26T09:00:00Z", "2026-11-26T09:10:00Z", "0.10", "-100.0000", "0", "0", "0"),
            closedTrade("b3", "XAUUSD", "2026-11-26T10:00:00Z", "2026-11-26T10:10:00Z", "0.10", "0.0000", "0", "0", "0"),
            closedTrade("b4", "XAUUSD", "2026-11-26T11:00:00Z", "2026-11-26T11:10:00Z", "0.10", "0.0000", "0", "0", "0")
        );

        QuantMetricsResponse q = dataIntelligenceService.computeQuantMetrics(withBreakevens);

        assertThat(q.closedTradeCount()).isEqualTo(4);
        assertThat(q.expectancy()).isEqualByComparingTo("25.0000");
        assertThat(q.profitFactor()).isEqualByComparingTo("2.0000");
        assertThat(q.payoffRatio()).isEqualByComparingTo("2.0000");
        assertThat(q.kellyFractionPct()).isEqualByComparingTo("25.0000");
        assertThat(q.halfKellyFractionPct()).isEqualByComparingTo("12.5000");

        // All-breakeven trades: decisive = 0 -> Kelly & payoffRatio are null
        List<Trade> allBreakeven = List.of(
            closedTrade("be1", "EURUSD", "2026-11-26T08:00:00Z", "2026-11-26T08:10:00Z", "0.10", "0.0000", "0", "0", "0"),
            closedTrade("be2", "EURUSD", "2026-11-26T09:00:00Z", "2026-11-26T09:10:00Z", "0.10", "0.0000", "0", "0", "0")
        );
        QuantMetricsResponse be = dataIntelligenceService.computeQuantMetrics(allBreakeven);
        assertThat(be.payoffRatio()).isNull();
        assertThat(be.kellyFractionPct()).isNull();
        assertThat(be.halfKellyFractionPct()).isNull();
    }

    @Test
    void computeQuantMetricsDefensivelySortsUnsortedTradesForStreaksAndDrawdown() {
        // Deliberately unsorted: chronological order is t1 (+200), t2 (-100), t3 (+50), t4 (-25)
        // Chronological: maxWinStreak=1, maxLossStreak=1, maxDD=100, netPnl=125 -> recovery=1.2500
        List<Trade> unsorted = List.of(
            closedTrade("t3", "XAUUSD", "2026-11-26T09:50:00Z", "2026-11-26T10:00:00Z", "0.10", "50.0000", "0", "0", "0"),
            closedTrade("t1", "XAUUSD", "2026-11-26T07:50:00Z", "2026-11-26T08:00:00Z", "0.10", "200.0000", "0", "0", "0"),
            closedTrade("t4", "XAUUSD", "2026-11-26T10:50:00Z", "2026-11-26T11:00:00Z", "0.10", "-25.0000", "0", "0", "0"),
            closedTrade("t2", "XAUUSD", "2026-11-26T08:50:00Z", "2026-11-26T09:00:00Z", "0.10", "-100.0000", "0", "0", "0")
        );

        QuantMetricsResponse q = dataIntelligenceService.computeQuantMetrics(unsorted);

        assertThat(q.maxWinStreak()).isEqualTo(1);
        assertThat(q.maxLossStreak()).isEqualTo(1);
        assertThat(q.recoveryFactor()).isEqualByComparingTo("1.2500");
    }

    @Test
    void renderCsvSanitizesSymbolAndTimezoneFormulaInjection() {
        GoldTradeExportRow row1 = new GoldTradeExportRow(
            "t-1", "acc-1", "=ACCOUNT", "USD", "+07:00", "=CMD|' /C calc'!A0",
            "LONG", "CLOSED",
            Instant.parse("2026-11-26T08:00:00Z"), Instant.parse("2026-11-26T08:10:00Z"),
            new BigDecimal("0.1000"), new BigDecimal("0.1000"),
            new BigDecimal("2650.0000"), new BigDecimal("2660.0000"),
            new BigDecimal("100.0000"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            new BigDecimal("100.0000"), null, null,
            "-strat", "@emo", "+mistake", 4,
            "LONDON", 8, 4, 600L, "SCALP_LT_15M", "WIN", BigDecimal.ZERO, true
        );
        GoldTradeExportRow row2 = new GoldTradeExportRow(
            "t-2", "acc-1", "Normal Book", "USD", "-05:00", "+XAUUSD",
            "SHORT", "CLOSED",
            Instant.parse("2026-11-26T09:00:00Z"), Instant.parse("2026-11-26T09:10:00Z"),
            new BigDecimal("0.1000"), new BigDecimal("0.1000"),
            new BigDecimal("2660.0000"), new BigDecimal("2650.0000"),
            new BigDecimal("100.0000"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            new BigDecimal("100.0000"), null, null,
            null, null, null, null,
            "LONDON", 9, 4, 600L, "SCALP_LT_15M", "WIN", BigDecimal.ZERO, false
        );

        String csv = dataIntelligenceService.renderCsv(List.of(row1, row2));
        String[] lines = csv.trim().split("\n");

        assertThat(lines).hasSize(3);
        assertThat(lines[1]).contains("'=ACCOUNT,USD,'+07:00,'=CMD|' /C calc'!A0,");
        assertThat(lines[1]).contains("'-strat,'@emo,'+mistake,");
        assertThat(lines[2]).contains("Normal Book,USD,'-05:00,'+XAUUSD,");
    }

    @Test
    void behavioralAnomalyDetectorEnforcesMinSampleSizeSixAndFallsBackToGlobalForFiveTradeSymbol() {
        // 5 trades on GBPUSD (4 x 0.10 + 1 x 1.00): below Shiffler bound (n=6), so standalone cannot reach z >= 2.0
        List<Trade> fiveOnly = List.of(
            closedTrade("g1", "GBPUSD", "2026-11-20T08:00:00Z", "2026-11-20T08:30:00Z", "0.1000", "10.0000", "0", "0", "0"),
            closedTrade("g2", "GBPUSD", "2026-11-21T08:00:00Z", "2026-11-21T08:30:00Z", "0.1000", "10.0000", "0", "0", "0"),
            closedTrade("g3", "GBPUSD", "2026-11-22T08:00:00Z", "2026-11-22T08:30:00Z", "0.1000", "10.0000", "0", "0", "0"),
            closedTrade("g4", "GBPUSD", "2026-11-23T08:00:00Z", "2026-11-23T08:30:00Z", "0.1000", "10.0000", "0", "0", "0"),
            closedTrade("g5", "GBPUSD", "2026-11-24T08:00:00Z", "2026-11-24T08:30:00Z", "1.0000", "-200.0000", "0", "0", "0")
        );

        BehavioralAnomalyDetector.AnomalyAnalysis standalone = anomalyDetector.analyze(fiveOnly, ZoneOffset.UTC);
        assertThat(standalone.lotSpikeZScores()).isEmpty();
        assertThat(standalone.summary().lotSpikeCount()).isZero();

        // Add 2 EURUSD baseline trades -> total n=7 (global baseline >= 6), while GBPUSD still has 5 (< 6)
        // GBPUSD must fall back to global baseline: z = 6 / sqrt(7) = 2.2678 >= 2.0
        List<Trade> withGlobalBaseline = List.of(
            fiveOnly.get(0), fiveOnly.get(1), fiveOnly.get(2), fiveOnly.get(3), fiveOnly.get(4),
            closedTrade("e1", "EURUSD", "2026-11-25T08:00:00Z", "2026-11-25T08:30:00Z", "0.1000", "15.0000", "0", "0", "0"),
            closedTrade("e2", "EURUSD", "2026-11-26T08:00:00Z", "2026-11-26T08:30:00Z", "0.1000", "15.0000", "0", "0", "0")
        );

        BehavioralAnomalyDetector.AnomalyAnalysis fallback = anomalyDetector.analyze(withGlobalBaseline, ZoneOffset.UTC);
        assertThat(fallback.lotSpikeZScores()).containsOnlyKeys("g5");
        assertThat(fallback.lotSpikeZScores().get("g5")).isEqualByComparingTo("2.2678");
        assertThat(fallback.summary().lotSpikeCount()).isEqualTo(1);
        assertThat(fallback.summary().lotSpikeNetPnl()).isEqualByComparingTo("-200.0000");
    }

    @Test
    void behavioralAnomalyDetectorWindowedAnalysisUsesFullHistoryBaselinesAndScopesResults() {
        List<Trade> allClosed = List.of(
            // 5 prior days with 1 trade/day (0.10 lot XAUUSD); h5 closes as a loss 5 min before window start
            closedTrade("h1", "XAUUSD", "2026-11-20T08:00:00Z", "2026-11-20T08:30:00Z", "0.1000", "10.0000", "0", "0", "0"),
            closedTrade("h2", "XAUUSD", "2026-11-21T08:00:00Z", "2026-11-21T08:30:00Z", "0.1000", "10.0000", "0", "0", "0"),
            closedTrade("h3", "XAUUSD", "2026-11-22T08:00:00Z", "2026-11-22T08:30:00Z", "0.1000", "10.0000", "0", "0", "0"),
            closedTrade("h4", "XAUUSD", "2026-11-23T08:00:00Z", "2026-11-23T08:30:00Z", "0.1000", "10.0000", "0", "0", "0"),
            closedTrade("h5", "XAUUSD", "2026-11-24T23:40:00Z", "2026-11-24T23:55:00Z", "0.1000", "-50.0000", "0", "0", "0"),
            // Window day (2026-11-25): 5 trades (> max(4, 2*1.00)); w1 is boundary revenge + lot spike
            closedTrade("w1", "XAUUSD", "2026-11-25T00:05:00Z", "2026-11-25T00:20:00Z", "1.0000", "-100.0000", "0", "0", "0"),
            closedTrade("w2", "EURUSD", "2026-11-25T01:00:00Z", "2026-11-25T01:30:00Z", "0.1000", "20.0000", "0", "0", "0"),
            closedTrade("w3", "EURUSD", "2026-11-25T03:00:00Z", "2026-11-25T03:30:00Z", "0.1000", "20.0000", "0", "0", "0"),
            closedTrade("w4", "EURUSD", "2026-11-25T05:00:00Z", "2026-11-25T05:30:00Z", "0.1000", "20.0000", "0", "0", "0"),
            closedTrade("w5", "EURUSD", "2026-11-25T07:00:00Z", "2026-11-25T07:30:00Z", "0.1000", "20.0000", "0", "0", "0")
        );

        BehavioralAnomalyDetector.AnomalyAnalysis day6 = anomalyDetector.analyze(
            allClosed,
            ZoneOffset.UTC,
            Instant.parse("2026-11-25T00:00:00Z"),
            Instant.parse("2026-11-25T23:59:59Z")
        );

        assertThat(day6.revengeTradeIds()).containsExactly("w1");
        assertThat(day6.summary().revengeTradeCount()).isEqualTo(1);
        assertThat(day6.summary().revengeNetPnl()).isEqualByComparingTo("-100.0000");
        assertThat(day6.summary().nonRevengeNetPnl()).isEqualByComparingTo("80.0000");
        assertThat(day6.lotSpikeZScores()).containsOnlyKeys("w1");
        assertThat(day6.lotSpikeZScores().get("w1")).isEqualByComparingTo("2.0412");
        assertThat(day6.summary().lotSpikeCount()).isEqualTo(1);
        assertThat(day6.summary().lotSpikeNetPnl()).isEqualByComparingTo("-100.0000");
        assertThat(day6.overtradingDates()).containsExactly(LocalDate.of(2026, 11, 25));
        assertThat(day6.summary().overtradingDayCount()).isEqualTo(1);
        assertThat(day6.summary().overtradingNetPnl()).isEqualByComparingTo("-20.0000");
        assertThat(day6.summary().medianDailyTrades()).isEqualByComparingTo("1.00");

        // Pre-window slice excludes all Day 6 anomalies while still preserving in-window non-revenge PnL
        BehavioralAnomalyDetector.AnomalyAnalysis preWindow = anomalyDetector.analyze(
            allClosed,
            ZoneOffset.UTC,
            Instant.parse("2026-11-20T00:00:00Z"),
            Instant.parse("2026-11-24T23:59:59Z")
        );
        assertThat(preWindow.revengeTradeIds()).isEmpty();
        assertThat(preWindow.lotSpikeZScores()).isEmpty();
        assertThat(preWindow.overtradingDates()).isEmpty();
        assertThat(preWindow.summary().revengeNetPnl()).isEqualByComparingTo("0.0000");
        assertThat(preWindow.summary().nonRevengeNetPnl()).isEqualByComparingTo("-10.0000");
        assertThat(preWindow.summary().overtradingNetPnl()).isEqualByComparingTo("0.0000");
    }

    @Test
    void behavioralAnomalyDetectorSkipsNullOpenedAtForRevengeAndHandlesZeroDurationSelfTrade() {
        Trade p1 = closedTrade("p1", "XAUUSD", "2026-11-26T08:00:00Z", "2026-11-26T08:10:00Z", "0.10", "-50.0000", "0", "0", "0");
        // Missing openedAtUtc: must NOT be flagged as revenge even though closedAtUtc is 5 min after p1 loss
        Trade p2 = Trade.builder()
            .id("p2")
            .symbol("XAUUSD")
            .direction(Trade.Direction.LONG)
            .status(Trade.Status.CLOSED)
            .openedAtUtc(null)
            .closedAtUtc(Instant.parse("2026-11-26T08:15:00Z"))
            .openedVolume(new BigDecimal("0.10"))
            .closedVolume(new BigDecimal("0.10"))
            .remainingVolume(BigDecimal.ZERO)
            .realizedGrossPnl(new BigDecimal("-20.0000"))
            .commissionTotal(BigDecimal.ZERO)
            .swapTotal(BigDecimal.ZERO)
            .feeTotal(BigDecimal.ZERO)
            .realizedNetPnl(new BigDecimal("-20.0000"))
            .build();
        // Zero-duration trade opened 5 min after p2 loss -> flagged as revenge; must not match itself
        Trade p3 = closedTrade("p3", "XAUUSD", "2026-11-26T08:20:00Z", "2026-11-26T08:20:00Z", "0.10", "10.0000", "0", "0", "0");
        // Opened 5 min after p3 WIN -> NOT revenge
        Trade p4 = closedTrade("p4", "XAUUSD", "2026-11-26T08:25:00Z", "2026-11-26T08:30:00Z", "0.10", "10.0000", "0", "0", "0");

        BehavioralAnomalyDetector.AnomalyAnalysis analysis = anomalyDetector.analyze(
            List.of(p1, p2, p3, p4),
            ZoneOffset.UTC
        );

        assertThat(analysis.revengeTradeIds()).containsExactly("p3");
        assertThat(analysis.summary().flaggedSamples())
            .filteredOn(s -> "REVENGE_TRADE".equals(s.anomalyType()))
            .extracting(s -> s.tradeId() + ":" + s.metricValue().toPlainString())
            .containsExactly("p3:5.00");
    }

    @Test
    void serviceValidatesDateRangesDelegatesRefreshDirectlyAndFallsBackInvalidTimezoneToUtc() {
        TradingAccountRepository accountRepo = mock(TradingAccountRepository.class);
        TradeRepository tradeRepo = mock(TradeRepository.class);
        GoldMartService goldMartService = mock(GoldMartService.class);

        DataIntelligenceService service = new DataIntelligenceService(
            accountRepo, tradeRepo, null, goldMartService, anomalyDetector, null
        );

        Instant later = Instant.parse("2026-11-27T00:00:00Z");
        Instant earlier = Instant.parse("2026-11-26T00:00:00Z");

        assertThatThrownBy(() -> service.getOverview("acc-1", "user-1", later, earlier))
            .isInstanceOf(BusinessException.class)
            .satisfies(ex -> {
                BusinessException be = (BusinessException) ex;
                assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(be.getErrorCode()).isEqualTo("INVALID_DATE_RANGE");
            });

        assertThatThrownBy(() -> service.getDailyMart("acc-1", "user-1", LocalDate.of(2026, 11, 27), LocalDate.of(2026, 11, 26)))
            .isInstanceOf(BusinessException.class)
            .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("INVALID_DATE_RANGE"));

        assertThatThrownBy(() -> service.exportGoldTradesJson("acc-1", "user-1", later, earlier))
            .isInstanceOf(BusinessException.class)
            .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("INVALID_DATE_RANGE"));

        assertThatThrownBy(() -> service.exportGoldTradesCsv("acc-1", "user-1", later, earlier))
            .isInstanceOf(BusinessException.class)
            .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("INVALID_DATE_RANGE"));

        // refreshGoldMart must delegate straight to rebuildDailyMartAndSnapshotForOwner without a pre-lock read
        DataQualityReportResponse stubReport = new DataQualityReportResponse(
            "acc-1", "Main", "USD", 0, 0, 0, 0, 0, 0,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, true,
            new BigDecimal("100.0000"), null, null, null,
            new BigDecimal("100.00"), new BigDecimal("100.00"), new BigDecimal("100.00"),
            new BigDecimal("100.00"), new BigDecimal("100.00"), List.of()
        );
        when(goldMartService.rebuildDailyMartAndSnapshotForOwner("acc-1", "user-1")).thenReturn(stubReport);

        DataQualityReportResponse actualReport = service.refreshGoldMart("acc-1", "user-1");
        assertThat(actualReport).isSameAs(stubReport);
        verify(goldMartService).rebuildDailyMartAndSnapshotForOwner("acc-1", "user-1");
        verifyNoInteractions(accountRepo);

        // Invalid timezone on account falls back cleanly to UTC in getOverview
        TradingAccount invalidTzAccount = TradingAccount.builder()
            .id("acc-tz")
            .accountName("Legacy Book")
            .currency("USD")
            .timezone("Invalid/Timezone")
            .build();
        when(accountRepo.findByIdAndUserId("acc-tz", "user-1")).thenReturn(Optional.of(invalidTzAccount));
        when(tradeRepo.findAllByTradingAccountIdAndStatusOrderByClosedAtUtcAscIdAsc("acc-tz", Trade.Status.CLOSED))
            .thenReturn(List.of(
                closedTrade("tz1", "XAUUSD", "2026-11-26T08:00:00Z", "2026-11-26T08:10:00Z", "0.10", "50.0000", "0", "0", "0")
            ));

        DataIntelligenceOverviewResponse overview = service.getOverview("acc-tz", "user-1", null, null);
        assertThat(overview.heatmap()).hasSize(1);
        assertThat(overview.heatmap().get(0).hourOfDay()).isEqualTo(8);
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
