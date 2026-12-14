package com.tradingjournal.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.auth.User;
import com.tradingjournal.platform.intelligence.DataQualitySnapshot;
import com.tradingjournal.platform.intelligence.DataQualitySnapshotRepository;
import com.tradingjournal.platform.intelligence.FactDailyTradingMetric;
import com.tradingjournal.platform.intelligence.FactDailyTradingMetricRepository;
import com.tradingjournal.platform.mt5.Mt5Deal;
import com.tradingjournal.platform.mt5.Mt5Integration;
import com.tradingjournal.platform.trade.Trade;
import jakarta.persistence.EntityManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class SchemaValidationIT {

    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
        .withCommand("--default-time-zone=+00:00", "--character-set-server=utf8mb4", "--collation-server=utf8mb4_unicode_ci")
        .withEnv("TZ", "UTC");

    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private FactDailyTradingMetricRepository factDailyTradingMetricRepository;

    @Autowired
    private DataQualitySnapshotRepository dataQualitySnapshotRepository;

    @Test
    void flywayMigrationAppliesAllTablesAndViewsAndHibernateValidatePasses() {
        assertThat(flyway.info().current()).isNotNull();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("4");

        List<String> tables = jdbcTemplate.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'",
            String.class
        );

        assertThat(tables).contains(
            "users",
            "password_reset_tokens",
            "trading_accounts",
            "mt5_integrations",
            "trades",
            "mt5_deals",
            "trade_deal_allocations",
            "risk_rules",
            "risk_alerts",
            "fact_daily_trading_metrics",
            "data_quality_snapshots"
        );

        List<String> views = jdbcTemplate.queryForList(
            "SELECT table_name FROM information_schema.views WHERE table_schema = DATABASE()",
            String.class
        );

        assertThat(views).contains(
            "vw_gold_trade_fact",
            "vw_gold_session_performance",
            "vw_gold_symbol_performance"
        );
    }

    @Test
    @Transactional
    void unsignedBigIntTicketsRoundTripUpToMaxUlongWithoutOverflow() {
        BigInteger maxUnsigned64 = new BigInteger("18446744073709551615");

        User user = User.builder()
            .email("spike@tradingjournal.test")
            .passwordHash("$2a$12$abcdefghijklmnopqrstuuABCDEFGHIJKLMNOPQRSTUVWXYZ01234")
            .fullName("Spike Validator")
            .role(User.Role.USER)
            .status(User.Status.ACTIVE)
            .build();
        entityManager.persist(user);

        TradingAccount account = TradingAccount.builder()
            .user(user)
            .accountName("IC Markets Demo")
            .brokerName("IC Markets")
            .mt5Server("ICMarketsSC-Demo")
            .mt5LoginHash("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
            .mt5LoginMasked("****6789")
            .accountType(TradingAccount.AccountType.DEMO)
            .sourceType(TradingAccount.SourceType.MT5_SYNC)
            .currency("USD")
            .timezone("Asia/Bangkok")
            .initialBalance(new BigDecimal("10000.0000"))
            .currentBalance(new BigDecimal("10000.0000"))
            .currentEquity(new BigDecimal("10000.0000"))
            .build();
        entityManager.persist(account);

        Mt5Integration integration = Mt5Integration.builder()
            .tradingAccount(account)
            .tokenHash("fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210")
            .tokenPrefix("tj_live_")
            .lastSyncedDealTicket(maxUnsigned64)
            .build();
        entityManager.persist(integration);

        Mt5Deal deal = Mt5Deal.builder()
            .tradingAccount(account)
            .integration(integration)
            .externalDealTicket(maxUnsigned64)
            .externalOrderTicket(maxUnsigned64.subtract(BigInteger.ONE))
            .externalPositionId(maxUnsigned64.subtract(BigInteger.TWO))
            .symbol("XAUUSD")
            .dealType(Mt5Deal.DealType.BUY)
            .entryType(Mt5Deal.EntryType.IN)
            .tradingDeal(true)
            .volume(new BigDecimal("0.1000"))
            .price(new BigDecimal("2650.12000000"))
            .profit(BigDecimal.ZERO)
            .commission(new BigDecimal("-0.7000"))
            .swap(BigDecimal.ZERO)
            .fee(BigDecimal.ZERO)
            .magicNumber(maxUnsigned64)
            .dealTimeMsc(1732635000123L)
            .serverUtcOffsetSec(7200)
            .dealTimeUtc(Instant.parse("2026-11-26T15:30:00.123Z"))
            .build();
        entityManager.persist(deal);

        Trade trade = Trade.builder()
            .tradingAccount(account)
            .mt5PositionId(maxUnsigned64.subtract(BigInteger.TWO))
            .legNo(1)
            .sourceType(Trade.SourceType.MT5_SYNC)
            .symbol("XAUUSD")
            .direction(Trade.Direction.LONG)
            .status(Trade.Status.OPEN)
            .openedAtUtc(Instant.parse("2026-11-26T15:30:00.123Z"))
            .avgEntryPrice(new BigDecimal("2650.12000000"))
            .openedVolume(new BigDecimal("0.1000"))
            .remainingVolume(new BigDecimal("0.1000"))
            .build();
        entityManager.persist(trade);

        entityManager.flush();
        entityManager.clear();

        Mt5Deal reloaded = entityManager.find(Mt5Deal.class, deal.getId());
        assertThat(reloaded).isNotNull();
        assertThat(reloaded.getExternalDealTicket()).isEqualTo(maxUnsigned64);
        assertThat(reloaded.getMagicNumber()).isEqualTo(maxUnsigned64);

        // Verify raw MySQL DATETIME(3) stores exact ISO Gregorian year (2026), never Thai Buddhist Era (2569)
        Integer rawStoredYear = jdbcTemplate.queryForObject(
            "SELECT YEAR(deal_time_utc) FROM mt5_deals WHERE id = ?",
            Integer.class,
            deal.getId()
        );
        assertThat(rawStoredYear).isEqualTo(2026);
    }

    @Test
    void jacksonSerializesMoneyAsPlainStringWithoutScientificNotation() throws Exception {
        Map<String, Object> payload = Map.of(
            "money", new BigDecimal("1250.5000"),
            "strippedMoney", new BigDecimal("1000.0000").stripTrailingZeros(),
            "ticket", new BigInteger("18446744073709551615"),
            "cursorTimeMsc", 1732635000123L,
            "timestamp", Instant.parse("2026-11-26T15:30:00.123Z")
        );

        String json = objectMapper.writeValueAsString(payload);
        assertThat(json).contains("\"money\":\"1250.5000\"");
        assertThat(json).contains("\"strippedMoney\":\"1000\"");
        assertThat(json).doesNotContain("1E+3");
        assertThat(json).contains("\"ticket\":\"18446744073709551615\"");
        assertThat(json).contains("\"cursorTimeMsc\":\"1732635000123\"");
        assertThat(json).contains("\"timestamp\":\"2026-11-26T15:30:00.123Z\"");
    }

    @Test
    @Transactional
    void v4IntelligenceEntitiesPersistAndGoldViewsComputeExpectedMetrics() {
        User user = User.builder()
            .email("gold-mart@tradingjournal.test")
            .passwordHash("$2a$12$abcdefghijklmnopqrstuuABCDEFGHIJKLMNOPQRSTUVWXYZ01234")
            .fullName("Gold Mart Tester")
            .role(User.Role.USER)
            .status(User.Status.ACTIVE)
            .build();
        entityManager.persist(user);

        TradingAccount account = TradingAccount.builder()
            .user(user)
            .accountName("Gold Analytics Account")
            .brokerName("IC Markets")
            .mt5Server("ICMarketsSC-Live")
            .mt5LoginHash("abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789")
            .mt5LoginMasked("****1234")
            .accountType(TradingAccount.AccountType.PERSONAL)
            .sourceType(TradingAccount.SourceType.MT5_SYNC)
            .currency("USD")
            .timezone("UTC")
            .initialBalance(new BigDecimal("10000.0000"))
            .currentBalance(new BigDecimal("10097.7500"))
            .currentEquity(new BigDecimal("10097.7500"))
            .build();
        entityManager.persist(account);

        Instant refreshedAt = Instant.parse("2026-11-26T18:00:00.123Z");
        FactDailyTradingMetric dailyMetric = factDailyTradingMetricRepository.save(
            FactDailyTradingMetric.builder()
                .tradingAccount(account)
                .tradeDateLocal(LocalDate.of(2026, 11, 26))
                .closedTradeCount(3)
                .winningTrades(1)
                .losingTrades(1)
                .breakevenTrades(1)
                .grossProfit(new BigDecimal("147.7500"))
                .grossLossAbs(new BigDecimal("50.0000"))
                .netPnl(new BigDecimal("97.7500"))
                .commissionTotal(new BigDecimal("-3.1000"))
                .swapTotal(new BigDecimal("-1.9000"))
                .feeTotal(new BigDecimal("-0.2500"))
                .totalVolume(new BigDecimal("0.8000"))
                .avgHoldingSeconds(5600L)
                .avgRMultiple(new BigDecimal("1.2500"))
                .taggedTradeCount(2)
                .revengeTradeCount(1)
                .lotSpikeTradeCount(0)
                .refreshedAtUtc(refreshedAt)
                .build()
        );

        Instant olderEvalAt = Instant.parse("2026-11-26T17:00:00.000Z");
        Instant latestEvalAt = Instant.parse("2026-11-26T18:05:00.456Z");
        dataQualitySnapshotRepository.save(
            DataQualitySnapshot.builder()
                .tradingAccount(account)
                .bronzeDealCount(6)
                .silverTradeCount(3)
                .goldDailyRowCount(1)
                .unallocatedTradingDeals(0)
                .incompleteTradeCount(0)
                .bronzeNetPnl(new BigDecimal("97.7500"))
                .silverNetPnl(new BigDecimal("97.7500"))
                .reconciliationDiff(BigDecimal.ZERO)
                .reconciliationPassed(true)
                .journalCompletenessPct(new BigDecimal("66.6667"))
                .ingestionLagSeconds(12L)
                .overallQualityScore(new BigDecimal("94.50"))
                .evaluatedAtUtc(olderEvalAt)
                .build()
        );
        DataQualitySnapshot latestSnapshot = dataQualitySnapshotRepository.save(
            DataQualitySnapshot.builder()
                .tradingAccount(account)
                .bronzeDealCount(8)
                .silverTradeCount(4)
                .goldDailyRowCount(1)
                .unallocatedTradingDeals(1)
                .incompleteTradeCount(0)
                .bronzeNetPnl(new BigDecimal("97.7500"))
                .silverNetPnl(new BigDecimal("97.2500"))
                .reconciliationDiff(new BigDecimal("0.5000"))
                .reconciliationPassed(false)
                .journalCompletenessPct(new BigDecimal("75.0000"))
                .ingestionLagSeconds(null)
                .overallQualityScore(new BigDecimal("82.25"))
                .evaluatedAtUtc(latestEvalAt)
                .build()
        );

        // Trade 1: CLOSED, LONDON (hour 8 UTC), 600s -> SCALP_LT_15M, WIN, tagged
        Trade trade1 = Trade.builder()
            .tradingAccount(account)
            .mt5PositionId(BigInteger.valueOf(1001L))
            .legNo(1)
            .sourceType(Trade.SourceType.MT5_SYNC)
            .symbol("XAUUSD")
            .direction(Trade.Direction.LONG)
            .status(Trade.Status.CLOSED)
            .openedAtUtc(Instant.parse("2026-11-26T08:00:00Z"))
            .closedAtUtc(Instant.parse("2026-11-26T08:10:00Z"))
            .avgEntryPrice(new BigDecimal("2650.00000000"))
            .avgExitPrice(new BigDecimal("2665.00000000"))
            .openedVolume(new BigDecimal("0.2000"))
            .closedVolume(new BigDecimal("0.2000"))
            .remainingVolume(BigDecimal.ZERO)
            .realizedGrossPnl(new BigDecimal("150.0000"))
            .commissionTotal(new BigDecimal("-1.4000"))
            .swapTotal(new BigDecimal("-0.6000"))
            .feeTotal(new BigDecimal("-0.2500"))
            .realizedNetPnl(new BigDecimal("147.7500"))
            .initialRiskAmount(new BigDecimal("75.0000"))
            .rMultiple(new BigDecimal("1.9700"))
            .strategyTag("London Breakout")
            .emotionTag("CALM")
            .rating(5)
            .build();

        // Trade 2: CLOSED, LONDON (hour 9 UTC), 5400s -> INTRADAY_15M_2H, LOSS, blank tag -> untagged
        Trade trade2 = Trade.builder()
            .tradingAccount(account)
            .mt5PositionId(BigInteger.valueOf(1002L))
            .legNo(1)
            .sourceType(Trade.SourceType.MT5_SYNC)
            .symbol("XAUUSD")
            .direction(Trade.Direction.SHORT)
            .status(Trade.Status.CLOSED)
            .openedAtUtc(Instant.parse("2026-11-26T09:00:00Z"))
            .closedAtUtc(Instant.parse("2026-11-26T10:30:00Z"))
            .avgEntryPrice(new BigDecimal("2670.00000000"))
            .avgExitPrice(new BigDecimal("2675.00000000"))
            .openedVolume(new BigDecimal("0.1000"))
            .closedVolume(new BigDecimal("0.1000"))
            .remainingVolume(BigDecimal.ZERO)
            .realizedGrossPnl(new BigDecimal("-48.0000"))
            .commissionTotal(new BigDecimal("-0.7000"))
            .swapTotal(new BigDecimal("-1.3000"))
            .feeTotal(BigDecimal.ZERO)
            .realizedNetPnl(new BigDecimal("-50.0000"))
            .strategyTag("   ")
            .emotionTag(null)
            .build();

        // Trade 3: CLOSED, LONDON_NY_OVERLAP (hour 13 UTC), 10800s -> SESSION_2H_24H, BREAKEVEN, emotion-tagged
        Trade trade3 = Trade.builder()
            .tradingAccount(account)
            .mt5PositionId(BigInteger.valueOf(1003L))
            .legNo(1)
            .sourceType(Trade.SourceType.MT5_SYNC)
            .symbol("EURUSD")
            .direction(Trade.Direction.LONG)
            .status(Trade.Status.CLOSED)
            .openedAtUtc(Instant.parse("2026-11-26T13:00:00Z"))
            .closedAtUtc(Instant.parse("2026-11-26T16:00:00Z"))
            .avgEntryPrice(new BigDecimal("1.05000000"))
            .avgExitPrice(new BigDecimal("1.05020000"))
            .openedVolume(new BigDecimal("0.5000"))
            .closedVolume(new BigDecimal("0.5000"))
            .remainingVolume(BigDecimal.ZERO)
            .realizedGrossPnl(new BigDecimal("1.0000"))
            .commissionTotal(new BigDecimal("-1.0000"))
            .swapTotal(BigDecimal.ZERO)
            .feeTotal(BigDecimal.ZERO)
            .realizedNetPnl(BigDecimal.ZERO)
            .strategyTag(null)
            .emotionTag("FOCUSED")
            .build();

        // Trade 4: OPEN control trade (NEW_YORK hour 17 UTC) — must be excluded from session/symbol CLOSED rollups
        Trade trade4 = Trade.builder()
            .tradingAccount(account)
            .mt5PositionId(BigInteger.valueOf(1004L))
            .legNo(1)
            .sourceType(Trade.SourceType.MT5_SYNC)
            .symbol("EURUSD")
            .direction(Trade.Direction.SHORT)
            .status(Trade.Status.OPEN)
            .openedAtUtc(Instant.parse("2026-11-26T17:00:00Z"))
            .avgEntryPrice(new BigDecimal("1.05500000"))
            .openedVolume(new BigDecimal("0.3000"))
            .remainingVolume(new BigDecimal("0.3000"))
            .build();

        entityManager.persist(trade1);
        entityManager.persist(trade2);
        entityManager.persist(trade3);
        entityManager.persist(trade4);

        entityManager.flush();
        entityManager.clear();

        // 1. Verify FactDailyTradingMetric round-trip and repository queries
        List<FactDailyTradingMetric> dailyMetrics = factDailyTradingMetricRepository
            .findAllByTradingAccountIdOrderByTradeDateLocalAsc(account.getId());
        assertThat(dailyMetrics).hasSize(1);
        FactDailyTradingMetric reloadedMetric = dailyMetrics.get(0);
        assertThat(reloadedMetric.getId()).isEqualTo(dailyMetric.getId());
        assertThat(reloadedMetric.getTradeDateLocal()).isEqualTo(LocalDate.of(2026, 11, 26));
        assertThat(reloadedMetric.getClosedTradeCount()).isEqualTo(3);
        assertThat(reloadedMetric.getGrossProfit()).isEqualByComparingTo("147.7500");
        assertThat(reloadedMetric.getGrossLossAbs()).isEqualByComparingTo("50.0000");
        assertThat(reloadedMetric.getNetPnl()).isEqualByComparingTo("97.7500");
        assertThat(reloadedMetric.getTotalVolume()).isEqualByComparingTo("0.8000");
        assertThat(reloadedMetric.getAvgHoldingSeconds()).isEqualTo(5600L);
        assertThat(reloadedMetric.getAvgRMultiple()).isEqualByComparingTo("1.2500");
        assertThat(reloadedMetric.getTaggedTradeCount()).isEqualTo(2);
        assertThat(reloadedMetric.getRevengeTradeCount()).isEqualTo(1);
        assertThat(reloadedMetric.getRefreshedAtUtc()).isEqualTo(refreshedAt);
        assertThat(factDailyTradingMetricRepository.countByTradingAccountId(account.getId())).isEqualTo(1L);
        assertThat(factDailyTradingMetricRepository.findAllByTradingAccountIdAndTradeDateLocalBetweenOrderByTradeDateLocalAsc(
            account.getId(), LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 27)
        )).hasSize(1);

        // 2. Verify DataQualitySnapshot round-trip and repository queries
        List<DataQualitySnapshot> snapshots = dataQualitySnapshotRepository
            .findTop10ByTradingAccountIdOrderByEvaluatedAtUtcDesc(account.getId());
        assertThat(snapshots).hasSize(2);
        DataQualitySnapshot topSnapshot = dataQualitySnapshotRepository
            .findTopByTradingAccountIdOrderByEvaluatedAtUtcDesc(account.getId())
            .orElseThrow();
        assertThat(topSnapshot.getId()).isEqualTo(latestSnapshot.getId());
        assertThat(topSnapshot.getBronzeDealCount()).isEqualTo(8);
        assertThat(topSnapshot.getSilverTradeCount()).isEqualTo(4);
        assertThat(topSnapshot.getUnallocatedTradingDeals()).isEqualTo(1);
        assertThat(topSnapshot.getReconciliationDiff()).isEqualByComparingTo("0.5000");
        assertThat(topSnapshot.isReconciliationPassed()).isFalse();
        assertThat(topSnapshot.getJournalCompletenessPct()).isEqualByComparingTo("75.0000");
        assertThat(topSnapshot.getIngestionLagSeconds()).isNull();
        assertThat(topSnapshot.getOverallQualityScore()).isEqualByComparingTo("82.25");
        assertThat(topSnapshot.getEvaluatedAtUtc()).isEqualTo(latestEvalAt);

        // 3. Verify vw_gold_trade_fact derived attributes
        Map<String, Object> fact1 = jdbcTemplate.queryForMap(
            "SELECT * FROM vw_gold_trade_fact WHERE trade_id = ?",
            trade1.getId()
        );
        assertThat(fact1.get("user_id")).isEqualTo(user.getId());
        assertThat(fact1.get("trading_session")).isEqualTo("LONDON");
        assertThat(((Number) fact1.get("open_hour_utc")).intValue()).isEqualTo(8);
        assertThat(((Number) fact1.get("open_day_of_week")).intValue()).isEqualTo(4);
        assertThat(((Number) fact1.get("holding_duration_sec")).longValue()).isEqualTo(600L);
        assertThat(fact1.get("holding_bucket")).isEqualTo("SCALP_LT_15M");
        assertThat(fact1.get("outcome")).isEqualTo("WIN");
        assertThat((BigDecimal) fact1.get("total_cost_abs")).isEqualByComparingTo("2.2500");
        assertThat(((Number) fact1.get("is_journal_tagged")).intValue()).isEqualTo(1);

        Map<String, Object> fact2 = jdbcTemplate.queryForMap(
            "SELECT * FROM vw_gold_trade_fact WHERE trade_id = ?",
            trade2.getId()
        );
        assertThat(fact2.get("trading_session")).isEqualTo("LONDON");
        assertThat(((Number) fact2.get("holding_duration_sec")).longValue()).isEqualTo(5400L);
        assertThat(fact2.get("holding_bucket")).isEqualTo("INTRADAY_15M_2H");
        assertThat(fact2.get("outcome")).isEqualTo("LOSS");
        assertThat((BigDecimal) fact2.get("total_cost_abs")).isEqualByComparingTo("2.0000");
        assertThat(((Number) fact2.get("is_journal_tagged")).intValue()).isEqualTo(0);

        Map<String, Object> fact3 = jdbcTemplate.queryForMap(
            "SELECT * FROM vw_gold_trade_fact WHERE trade_id = ?",
            trade3.getId()
        );
        assertThat(fact3.get("trading_session")).isEqualTo("LONDON_NY_OVERLAP");
        assertThat(((Number) fact3.get("holding_duration_sec")).longValue()).isEqualTo(10800L);
        assertThat(fact3.get("holding_bucket")).isEqualTo("SESSION_2H_24H");
        assertThat(fact3.get("outcome")).isEqualTo("BREAKEVEN");
        assertThat((BigDecimal) fact3.get("total_cost_abs")).isEqualByComparingTo("1.0000");
        assertThat(((Number) fact3.get("is_journal_tagged")).intValue()).isEqualTo(1);

        Map<String, Object> fact4 = jdbcTemplate.queryForMap(
            "SELECT * FROM vw_gold_trade_fact WHERE trade_id = ?",
            trade4.getId()
        );
        assertThat(fact4.get("trading_session")).isEqualTo("NEW_YORK");
        assertThat(fact4.get("holding_duration_sec")).isNull();
        assertThat(fact4.get("holding_bucket")).isNull();

        // 4. Verify vw_gold_session_performance rollup (CLOSED only)
        List<Map<String, Object>> sessionRows = jdbcTemplate.queryForList(
            "SELECT * FROM vw_gold_session_performance WHERE trading_account_id = ? ORDER BY trading_session ASC",
            account.getId()
        );
        assertThat(sessionRows).hasSize(2);

        Map<String, Object> londonRow = sessionRows.get(0);
        assertThat(londonRow.get("trading_session")).isEqualTo("LONDON");
        assertThat(((Number) londonRow.get("closed_trade_count")).longValue()).isEqualTo(2L);
        assertThat(((Number) londonRow.get("winning_trades")).longValue()).isEqualTo(1L);
        assertThat(((Number) londonRow.get("losing_trades")).longValue()).isEqualTo(1L);
        assertThat(((Number) londonRow.get("breakeven_trades")).longValue()).isEqualTo(0L);
        assertThat((BigDecimal) londonRow.get("win_rate_pct")).isEqualByComparingTo("50.0000");
        assertThat((BigDecimal) londonRow.get("gross_profit")).isEqualByComparingTo("147.7500");
        assertThat((BigDecimal) londonRow.get("gross_loss_abs")).isEqualByComparingTo("50.0000");
        assertThat((BigDecimal) londonRow.get("net_pnl")).isEqualByComparingTo("97.7500");
        assertThat((BigDecimal) londonRow.get("total_cost_abs")).isEqualByComparingTo("4.2500");
        assertThat((BigDecimal) londonRow.get("total_volume")).isEqualByComparingTo("0.3000");
        assertThat(((Number) londonRow.get("avg_holding_seconds")).longValue()).isEqualTo(3000L);

        Map<String, Object> overlapRow = sessionRows.get(1);
        assertThat(overlapRow.get("trading_session")).isEqualTo("LONDON_NY_OVERLAP");
        assertThat(((Number) overlapRow.get("closed_trade_count")).longValue()).isEqualTo(1L);
        assertThat(((Number) overlapRow.get("breakeven_trades")).longValue()).isEqualTo(1L);
        assertThat((BigDecimal) overlapRow.get("win_rate_pct")).isEqualByComparingTo("0.0000");
        assertThat((BigDecimal) overlapRow.get("net_pnl")).isEqualByComparingTo("0.0000");
        assertThat((BigDecimal) overlapRow.get("total_cost_abs")).isEqualByComparingTo("1.0000");
        assertThat((BigDecimal) overlapRow.get("total_volume")).isEqualByComparingTo("0.5000");
        assertThat(((Number) overlapRow.get("avg_holding_seconds")).longValue()).isEqualTo(10800L);

        // 5. Verify vw_gold_symbol_performance rollup (CLOSED only)
        List<Map<String, Object>> symbolRows = jdbcTemplate.queryForList(
            "SELECT * FROM vw_gold_symbol_performance WHERE trading_account_id = ? ORDER BY symbol ASC",
            account.getId()
        );
        assertThat(symbolRows).hasSize(2);

        Map<String, Object> eurUsdRow = symbolRows.get(0);
        assertThat(eurUsdRow.get("symbol")).isEqualTo("EURUSD");
        assertThat(((Number) eurUsdRow.get("closed_trade_count")).longValue()).isEqualTo(1L);
        assertThat(((Number) eurUsdRow.get("breakeven_trades")).longValue()).isEqualTo(1L);
        assertThat((BigDecimal) eurUsdRow.get("win_rate_pct")).isEqualByComparingTo("0.0000");
        assertThat((BigDecimal) eurUsdRow.get("net_pnl")).isEqualByComparingTo("0.0000");
        assertThat((BigDecimal) eurUsdRow.get("total_volume")).isEqualByComparingTo("0.5000");
        assertThat(((Number) eurUsdRow.get("avg_holding_seconds")).longValue()).isEqualTo(10800L);

        Map<String, Object> xauUsdRow = symbolRows.get(1);
        assertThat(xauUsdRow.get("symbol")).isEqualTo("XAUUSD");
        assertThat(((Number) xauUsdRow.get("closed_trade_count")).longValue()).isEqualTo(2L);
        assertThat(((Number) xauUsdRow.get("winning_trades")).longValue()).isEqualTo(1L);
        assertThat(((Number) xauUsdRow.get("losing_trades")).longValue()).isEqualTo(1L);
        assertThat(((Number) xauUsdRow.get("breakeven_trades")).longValue()).isEqualTo(0L);
        assertThat((BigDecimal) xauUsdRow.get("win_rate_pct")).isEqualByComparingTo("50.0000");
        assertThat((BigDecimal) xauUsdRow.get("gross_profit")).isEqualByComparingTo("147.7500");
        assertThat((BigDecimal) xauUsdRow.get("gross_loss_abs")).isEqualByComparingTo("50.0000");
        assertThat((BigDecimal) xauUsdRow.get("net_pnl")).isEqualByComparingTo("97.7500");
        assertThat((BigDecimal) xauUsdRow.get("total_cost_abs")).isEqualByComparingTo("4.2500");
        assertThat((BigDecimal) xauUsdRow.get("total_volume")).isEqualByComparingTo("0.3000");
        assertThat(((Number) xauUsdRow.get("avg_holding_seconds")).longValue()).isEqualTo(3000L);
    }
}
