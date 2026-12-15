package com.tradingjournal.platform.intelligence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.auth.UserRepository;
import com.tradingjournal.platform.mt5.Mt5DealRepository;
import com.tradingjournal.platform.mt5.Mt5IntegrationRepository;
import com.tradingjournal.platform.risk.RiskAlertRepository;
import com.tradingjournal.platform.risk.RiskRuleRepository;
import com.tradingjournal.platform.trade.Trade;
import com.tradingjournal.platform.trade.TradeDealAllocationRepository;
import com.tradingjournal.platform.trade.TradeJournalUpdatedEvent;
import com.tradingjournal.platform.trade.TradeRepository;
import com.tradingjournal.platform.trade.TradesNormalizedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@AutoConfigureMockMvc
class DataIntelligenceIT {

    private static final int SERVER_UTC_OFFSET_SEC = 7200;
    private static final long SERVER_OFFSET_MS = SERVER_UTC_OFFSET_SEC * 1000L;

    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
        .withCommand(
            "--default-time-zone=+00:00",
            "--character-set-server=utf8mb4",
            "--collation-server=utf8mb4_unicode_ci"
        )
        .withEnv("TZ", "UTC");

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private DataQualitySnapshotRepository dataQualitySnapshotRepository;
    @Autowired private FactDailyTradingMetricRepository factDailyTradingMetricRepository;
    @Autowired private RiskAlertRepository riskAlertRepository;
    @Autowired private RiskRuleRepository riskRuleRepository;
    @Autowired private TradeDealAllocationRepository allocationRepository;
    @Autowired private TradeRepository tradeRepository;
    @Autowired private Mt5DealRepository mt5DealRepository;
    @Autowired private Mt5IntegrationRepository mt5IntegrationRepository;
    @Autowired private TradingAccountRepository tradingAccountRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private GoldMartRefreshEventListener goldMartRefreshEventListener;
    @Autowired private ApplicationEventPublisher eventPublisher;
    @Autowired private TransactionTemplate transactionTemplate;

    @BeforeEach
    void cleanDb() {
        dataQualitySnapshotRepository.deleteAll();
        factDailyTradingMetricRepository.deleteAll();
        riskAlertRepository.deleteAll();
        riskRuleRepository.deleteAll();
        allocationRepository.deleteAll();
        tradeRepository.deleteAll();
        mt5DealRepository.deleteAll();
        mt5IntegrationRepository.deleteAll();
        tradingAccountRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void endToEndMt5SyncAutoRefreshesGoldMartReconcilesBronzeSilverAndServesIntelligenceApisAndExports() throws Exception {
        // Account name starts with '=' to verify CSV formula-injection neutralization end-to-end
        AccountFixture fx = provisionAccount(
            "intel.owner@example.com",
            "=CMD|Main Book",
            "ICMarketsSC-Demo",
            "81000001",
            "Asia/Bangkok",
            "10000.0000"
        );

        // 1. MT5 batch sync:
        //    - 1 BALANCE deposit (+10000, non-trading)
        //    - Pos 1 (XAUUSD, 08:00Z -> 08:10Z, LONDON, SCALP_LT_15M): gross +150, comm -2.80, swap -0.20 => net +147.00
        //    - Pos 2 (XAUUSD, 08:15Z -> 08:45Z, LONDON, INTRADAY_15M_2H): gross -48, comm -2.00 => net -50.00
        //    - Pos 3 (EURUSD, 08:50Z -> 09:20Z, LONDON, 5m after Pos 2 loss => REVENGE_TRADE): gross -18, comm -2.00 => net -20.00
        //    Total trading net PnL = 147 - 50 - 20 = 77.0000
        postBatch(fx.eaToken, "ICMarketsSC-Demo", "81000001", List.of(
            deal("901000", null, null, null, "BALANCE", "NONE", "0.0000", "0.0000", "10000.0000", "0.0000", "0.0000", "0.0000",
                brokerTimeMs("2026-11-26T07:00:00Z")),
            deal("901001", "801001", "701001", "XAUUSD", "BUY", "IN", "0.2000", "2650.0000", "0.0000", "-1.4000", "0.0000", "0.0000",
                brokerTimeMs("2026-11-26T08:00:00Z")),
            deal("901002", "801002", "701001", "XAUUSD", "SELL", "OUT", "0.2000", "2657.5000", "150.0000", "-1.4000", "-0.2000", "0.0000",
                brokerTimeMs("2026-11-26T08:10:00Z")),
            deal("901003", "801003", "701002", "XAUUSD", "SELL", "IN", "0.1000", "2660.0000", "0.0000", "-1.0000", "0.0000", "0.0000",
                brokerTimeMs("2026-11-26T08:15:00Z")),
            deal("901004", "801004", "701002", "XAUUSD", "BUY", "OUT", "0.1000", "2664.8000", "-48.0000", "-1.0000", "0.0000", "0.0000",
                brokerTimeMs("2026-11-26T08:45:00Z")),
            deal("901005", "801005", "701003", "EURUSD", "BUY", "IN", "0.1000", "1.0500", "0.0000", "-1.0000", "0.0000", "0.0000",
                brokerTimeMs("2026-11-26T08:50:00Z")),
            deal("901006", "801006", "701003", "EURUSD", "SELL", "OUT", "0.1000", "1.0482", "-18.0000", "-1.0000", "0.0000", "0.0000",
                brokerTimeMs("2026-11-26T09:20:00Z"))
        ));

        // 2. Verify post-commit GoldMartRefreshEventListener populated Gold mart & DataQualitySnapshot automatically
        List<FactDailyTradingMetric> autoMart = factDailyTradingMetricRepository
            .findAllByTradingAccountIdOrderByTradeDateLocalAsc(fx.accountId);
        assertThat(autoMart).hasSize(1);
        FactDailyTradingMetric initialDay = autoMart.get(0);
        assertThat(initialDay.getTradeDateLocal()).isEqualTo(LocalDate.of(2026, 11, 26));
        assertThat(initialDay.getClosedTradeCount()).isEqualTo(3);
        assertThat(initialDay.getWinningTrades()).isEqualTo(1);
        assertThat(initialDay.getLosingTrades()).isEqualTo(2);
        assertThat(initialDay.getNetPnl()).isEqualByComparingTo("77.0000");
        assertThat(initialDay.getRevengeTradeCount()).isEqualTo(1);
        assertThat(initialDay.getTaggedTradeCount()).isEqualTo(0);

        List<DataQualitySnapshot> snapshotsAfterSync = dataQualitySnapshotRepository
            .findTop10ByTradingAccountIdOrderByEvaluatedAtUtcDesc(fx.accountId);
        assertThat(snapshotsAfterSync).hasSize(1);
        assertThat(snapshotsAfterSync.get(0).getBronzeDealCount()).isEqualTo(7);
        assertThat(snapshotsAfterSync.get(0).getSilverTradeCount()).isEqualTo(3);
        assertThat(snapshotsAfterSync.get(0).getGoldDailyRowCount()).isEqualTo(1);
        assertThat(snapshotsAfterSync.get(0).getReconciliationDiff()).isEqualByComparingTo("0.0000");
        assertThat(snapshotsAfterSync.get(0).isReconciliationPassed()).isTrue();

        // 3. Verify GET /data-quality reports exact Bronze-to-Silver reconciliation
        mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/data-quality")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.bronzeDealCount").value(7))
            .andExpect(jsonPath("$.silverTradeCount").value(3))
            .andExpect(jsonPath("$.goldDailyRowCount").value(1))
            .andExpect(jsonPath("$.allocationRowCount").value(6))
            .andExpect(jsonPath("$.unallocatedTradingDeals").value(0))
            .andExpect(jsonPath("$.incompleteTradeCount").value(0))
            .andExpect(jsonPath("$.bronzeNetPnl").value("77.0000"))
            .andExpect(jsonPath("$.silverNetPnl").value("77.0000"))
            .andExpect(jsonPath("$.reconciliationDiff").value("0.0000"))
            .andExpect(jsonPath("$.reconciliationPassed").value(true))
            .andExpect(jsonPath("$.journalCompletenessPct").value("0.0000"))
            .andExpect(jsonPath("$.accuracyScore").value("100.00"))
            .andExpect(jsonPath("$.lineageScore").value("100.00"))
            .andExpect(jsonPath("$.recentSnapshots.length()").value(1));

        // 4. PATCH journal on trade 1 -> verify TradeJournalUpdatedEvent refreshes Gold mart & snapshot
        List<Trade> trades = tradeRepository.findAllByTradingAccountIdOrderByOpenedAtUtcAscIdAsc(fx.accountId);
        assertThat(trades).hasSize(3);
        Trade firstTrade = trades.get(0);

        mockMvc.perform(patch("/api/v1/trades/" + firstTrade.getId() + "/journal")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "version", String.valueOf(firstTrade.getVersion()),
                    "strategyTag", "=SUM(A1:A2)",
                    "emotionTag", "CALM",
                    "mistakeTags", "+fomo",
                    "initialRiskAmount", "73.5000"
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.strategyTag").value("=SUM(A1:A2)"));

        FactDailyTradingMetric refreshedDay = factDailyTradingMetricRepository
            .findAllByTradingAccountIdOrderByTradeDateLocalAsc(fx.accountId)
            .get(0);
        assertThat(refreshedDay.getTaggedTradeCount()).isEqualTo(1);
        assertThat(refreshedDay.getAvgRMultiple()).isEqualByComparingTo("2.0000");

        List<DataQualitySnapshot> snapshotsAfterJournal = dataQualitySnapshotRepository
            .findTop10ByTradingAccountIdOrderByEvaluatedAtUtcDesc(fx.accountId);
        assertThat(snapshotsAfterJournal).hasSize(2);
        assertThat(snapshotsAfterJournal.get(0).getJournalCompletenessPct()).isEqualByComparingTo("33.3333");

        // 5. Verify GET /overview (Quant metrics, dimensions, Asia/Bangkok local heatmap, revenge anomaly)
        mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/overview")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accountId").value(fx.accountId))
            .andExpect(jsonPath("$.timezone").value("Asia/Bangkok"))
            .andExpect(jsonPath("$.quant.closedTradeCount").value(3))
            .andExpect(jsonPath("$.quant.netPnl").value("77.0000"))
            .andExpect(jsonPath("$.quant.grossProfit").value("147.0000"))
            .andExpect(jsonPath("$.quant.grossLossAbs").value("70.0000"))
            .andExpect(jsonPath("$.quant.winRatePct").value("33.3333"))
            .andExpect(jsonPath("$.quant.profitFactor").value("2.1000"))
            .andExpect(jsonPath("$.quant.totalCostAbs").value("7.0000"))
            .andExpect(jsonPath("$.bySession[0].key").value("LONDON"))
            .andExpect(jsonPath("$.bySession[0].tradeCount").value(3))
            .andExpect(jsonPath("$.bySymbol[0].key").value("XAUUSD"))
            .andExpect(jsonPath("$.bySymbol[0].tradeCount").value(2))
            .andExpect(jsonPath("$.bySymbol[1].key").value("EURUSD"))
            .andExpect(jsonPath("$.bySymbol[1].tradeCount").value(1))
            .andExpect(jsonPath("$.byStrategy[0].key").value("UNTAGGED"))
            .andExpect(jsonPath("$.byStrategy[0].tradeCount").value(2))
            .andExpect(jsonPath("$.byStrategy[1].key").value("=SUM(A1:A2)"))
            .andExpect(jsonPath("$.byStrategy[1].tradeCount").value(1))
            // All 3 trades opened between 08:00Z and 08:50Z = 15:00-15:50 Asia/Bangkok (Thursday -> dayOfWeek=4, hour=15)
            .andExpect(jsonPath("$.heatmap.length()").value(1))
            .andExpect(jsonPath("$.heatmap[0].dayOfWeek").value(4))
            .andExpect(jsonPath("$.heatmap[0].hourOfDay").value(15))
            .andExpect(jsonPath("$.heatmap[0].tradeCount").value(3))
            .andExpect(jsonPath("$.anomalies.revengeTradeCount").value(1))
            .andExpect(jsonPath("$.anomalies.revengeNetPnl").value("-20.0000"));

        // 6. Verify GET /daily-mart
        mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/daily-mart")
                .param("from", "2026-11-26")
                .param("to", "2026-11-26")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].tradeDateLocal").value("2026-11-26"))
            .andExpect(jsonPath("$[0].closedTradeCount").value(3))
            .andExpect(jsonPath("$[0].netPnl").value("77.0000"))
            .andExpect(jsonPath("$[0].taggedTradeCount").value(1))
            .andExpect(jsonPath("$[0].revengeTradeCount").value(1));

        // 7. Verify POST /refresh rebuilds cleanly without duplicating daily mart rows
        mockMvc.perform(post("/api/v1/intelligence/accounts/" + fx.accountId + "/refresh")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.goldDailyRowCount").value(1))
            .andExpect(jsonPath("$.reconciliationDiff").value("0.0000"))
            .andExpect(jsonPath("$.reconciliationPassed").value(true))
            .andExpect(jsonPath("$.journalCompletenessPct").value("33.3333"))
            .andExpect(jsonPath("$.recentSnapshots.length()").value(3));

        // 8. Verify GET /export?format=json returns exact UTC timestamps and stringified decimals
        MvcResult jsonExport = mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/export")
                .param("format", "json")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, org.hamcrest.Matchers.containsString(".json")))
            .andExpect(jsonPath("$.length()").value(3))
            .andExpect(jsonPath("$[0].symbol").value("XAUUSD"))
            .andExpect(jsonPath("$[0].openedAtUtc").value("2026-11-26T08:00:00Z"))
            .andExpect(jsonPath("$[0].closedAtUtc").value("2026-11-26T08:10:00Z"))
            .andExpect(jsonPath("$[0].realizedNetPnl").value("147.0000"))
            .andExpect(jsonPath("$[0].tradingSession").value("LONDON"))
            .andExpect(jsonPath("$[0].holdingBucket").value("SCALP_LT_15M"))
            .andExpect(jsonPath("$[0].outcome").value("WIN"))
            .andExpect(jsonPath("$[0].journalTagged").value(true))
            .andReturn();
        assertThat(readJson(jsonExport).get(0).get("totalCostAbs").asText()).isEqualTo("3.0000");

        // Verify UTC range filtering on /export?format=json
        mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/export")
                .param("format", "json")
                .param("from", "2026-11-26T08:30:00Z")
                .param("to", "2026-11-26T09:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].realizedNetPnl").value("-50.0000"));

        // 9. Verify GET /export?format=csv includes RFC 4180 + formula-injection neutralization
        MvcResult csvExport = mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/export")
                .param("format", "csv")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CONTENT_TYPE, org.hamcrest.Matchers.containsString("text/csv")))
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, org.hamcrest.Matchers.containsString(".csv")))
            .andReturn();

        String csvBody = csvExport.getResponse().getContentAsString();
        String[] lines = csvBody.trim().split("\n");
        assertThat(lines).hasSize(4); // header + 3 trade rows
        assertThat(lines[0]).startsWith("trade_id,trading_account_id,account_name,");
        assertThat(lines[1]).contains("'=CMD|Main Book");
        assertThat(lines[1]).contains("'=SUM(A1:A2)");
        assertThat(lines[1]).contains("'+fomo");

        // 10. Invalid export format -> 400 INVALID_EXPORT_FORMAT
        mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/export")
                .param("format", "xlsx")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_EXPORT_FORMAT"));
    }

    @Test
    void foreignUserGets404OnEveryIntelligenceEndpointAndUnauthenticatedGets401() throws Exception {
        AccountFixture userA = provisionAccount(
            "intel.a@example.com",
            "User A Book",
            "ICMarketsSC-Demo",
            "81000011",
            "UTC",
            "5000.0000"
        );
        AccountFixture userB = provisionAccount(
            "intel.b@example.com",
            "User B Book",
            "ICMarketsSC-Demo",
            "81000022",
            "UTC",
            "5000.0000"
        );

        // Unauthenticated -> 401
        mockMvc.perform(get("/api/v1/intelligence/accounts/" + userA.accountId + "/overview"))
            .andExpect(status().isUnauthorized());

        // User B -> User A account must return 404 (never 403) across ALL intelligence endpoints
        mockMvc.perform(get("/api/v1/intelligence/accounts/" + userA.accountId + "/overview")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/intelligence/accounts/" + userA.accountId + "/data-quality")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/intelligence/accounts/" + userA.accountId + "/daily-mart")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/intelligence/accounts/" + userA.accountId + "/refresh")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/intelligence/accounts/" + userA.accountId + "/export")
                .param("format", "csv")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/intelligence/accounts/" + userA.accountId + "/export")
                .param("format", "json")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());
    }

    @Test
    void validatesDateRangeAndMalformedParamsExposesCorsContentDispositionSanitizesCsvAndWindowsOverviewAnomalies() throws Exception {
        // Offset timezone "+07:00" and formula-prefixed symbol "=EVIL|SYM" verify CWE-1236 neutralization
        AccountFixture fx = provisionAccount(
            "intel.hardening@example.com",
            "Hardening Book",
            "ICMarketsSC-Demo",
            "81000033",
            "+07:00",
            "10000.0000"
        );

        postBatch(fx.eaToken, "ICMarketsSC-Demo", "81000033", List.of(
            deal("902001", "802001", "702001", "=EVIL|SYM", "BUY", "IN", "0.1000", "2650.0000", "0.0000", "-1.0000", "0.0000", "0.0000",
                brokerTimeMs("2026-11-26T08:00:00Z")),
            deal("902002", "802002", "702001", "=EVIL|SYM", "SELL", "OUT", "0.1000", "2645.0000", "-48.0000", "-1.0000", "0.0000", "0.0000",
                brokerTimeMs("2026-11-26T08:45:00Z")),
            // Opened 5 min after Pos 1 loss -> boundary revenge trade when overview window starts at 08:46:00Z
            deal("902003", "802003", "702002", "EURUSD", "BUY", "IN", "0.1000", "1.0500", "0.0000", "-1.0000", "0.0000", "0.0000",
                brokerTimeMs("2026-11-26T08:50:00Z")),
            deal("902004", "802004", "702002", "EURUSD", "SELL", "OUT", "0.1000", "1.0482", "-18.0000", "-1.0000", "0.0000", "0.0000",
                brokerTimeMs("2026-11-26T09:20:00Z"))
        ));

        // 1. Inverted date range (from > to) -> 400 INVALID_DATE_RANGE
        mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/overview")
                .param("from", "2026-11-27T00:00:00Z")
                .param("to", "2026-11-26T00:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_DATE_RANGE"));

        mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/daily-mart")
                .param("from", "2026-11-27")
                .param("to", "2026-11-26")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_DATE_RANGE"));

        mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/export")
                .param("format", "csv")
                .param("from", "2026-11-27T00:00:00Z")
                .param("to", "2026-11-26T00:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_DATE_RANGE"));

        mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/export")
                .param("format", "json")
                .param("from", "2026-11-27T00:00:00Z")
                .param("to", "2026-11-26T00:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_DATE_RANGE"));

        // 2. Malformed query parameters -> 400 INVALID_PARAMETER (no stack traces)
        MvcResult badParamRes = mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/overview")
                .param("from", "not-a-date")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_PARAMETER"))
            .andReturn();
        assertThat(badParamRes.getResponse().getContentAsString())
            .doesNotContain("Exception")
            .doesNotContain("at com.");

        mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/daily-mart")
                .param("from", "not-a-date")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_PARAMETER"));

        mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/export")
                .param("format", "csv")
                .param("to", "not-a-date")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_PARAMETER"));

        // 3. CORS preflight & cross-origin export expose Content-Disposition
        mockMvc.perform(options("/api/v1/intelligence/accounts/" + fx.accountId + "/export")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"));

        MvcResult corsExport = mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/export")
                .param("format", "csv")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"))
            .andExpect(header().string(
                HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS,
                org.hamcrest.Matchers.containsString(HttpHeaders.CONTENT_DISPOSITION)
            ))
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, org.hamcrest.Matchers.containsString(".csv")))
            .andReturn();

        // 4. CSV sanitizes offset timezone ("+07:00") and formula-prefixed symbol ("=EVIL|SYM")
        String csvBody = corsExport.getResponse().getContentAsString();
        assertThat(csvBody).contains("'+07:00");
        assertThat(csvBody).contains("'=EVIL|SYM");

        // 5. Windowed overview still detects boundary revenge trade whose predecessor closed before `from`
        mockMvc.perform(get("/api/v1/intelligence/accounts/" + fx.accountId + "/overview")
                .param("from", "2026-11-26T08:46:00Z")
                .param("to", "2026-11-26T10:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.quant.closedTradeCount").value(1))
            .andExpect(jsonPath("$.anomalies.revengeTradeCount").value(1))
            .andExpect(jsonPath("$.anomalies.revengeNetPnl").value("-20.0000"))
            .andExpect(jsonPath("$.anomalies.nonRevengeNetPnl").value("0.0000"));
    }

    @Test
    void goldMartPrunesSnapshotsBeyondRetentionCapAndPreservesRefreshedAtOnUnchangedDays() throws Exception {
        AccountFixture fxA = provisionAccount(
            "intel.retain.a@example.com",
            "Retention A",
            "ICMarketsSC-Demo",
            "81000041",
            "UTC",
            "10000.0000"
        );
        AccountFixture fxB = provisionAccount(
            "intel.retain.b@example.com",
            "Retention B",
            "ICMarketsSC-Demo",
            "81000042",
            "UTC",
            "10000.0000"
        );

        postBatch(fxA.eaToken, "ICMarketsSC-Demo", "81000041", List.of(
            deal("903001", "803001", "703001", "XAUUSD", "BUY", "IN", "0.1000", "2650.0000", "0.0000", "-1.0000", "0.0000", "0.0000",
                brokerTimeMs("2026-11-26T08:00:00Z")),
            deal("903002", "803002", "703001", "XAUUSD", "SELL", "OUT", "0.1000", "2655.0000", "52.0000", "-1.0000", "0.0000", "0.0000",
                brokerTimeMs("2026-11-26T08:15:00Z"))
        ));

        // Create 1 snapshot on account B to confirm pruning is strictly scoped by trading_account_id
        mockMvc.perform(post("/api/v1/intelligence/accounts/" + fxB.accountId + "/refresh")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fxB.jwt))
            .andExpect(status().isOk());
        assertThat(dataQualitySnapshotRepository.countByTradingAccountId(fxB.accountId)).isEqualTo(1L);

        // Pin existing daily mart row's refreshedAtUtc in the past to verify unchanged days are not dirtied
        Instant pinnedRefreshedAt = Instant.parse("2026-01-01T00:00:00Z");
        FactDailyTradingMetric dailyRow = factDailyTradingMetricRepository
            .findAllByTradingAccountIdOrderByTradeDateLocalAsc(fxA.accountId)
            .get(0);
        dailyRow.setRefreshedAtUtc(pinnedRefreshedAt);
        factDailyTradingMetricRepository.saveAndFlush(dailyRow);

        // Seed 52 older snapshots on account A (total 53 before refresh -> 54 on insert -> pruned to 50)
        TradingAccount accountA = tradingAccountRepository.findById(fxA.accountId).orElseThrow();
        Instant oldBase = Instant.parse("2026-02-01T00:00:00Z");
        List<DataQualitySnapshot> seeded = new ArrayList<>(52);
        for (int i = 0; i < 52; i++) {
            seeded.add(DataQualitySnapshot.builder()
                .tradingAccount(accountA)
                .bronzeDealCount(2)
                .silverTradeCount(1)
                .goldDailyRowCount(1)
                .unallocatedTradingDeals(0)
                .incompleteTradeCount(0)
                .bronzeNetPnl(new BigDecimal("50.0000"))
                .silverNetPnl(new BigDecimal("50.0000"))
                .reconciliationDiff(BigDecimal.ZERO.setScale(4))
                .reconciliationPassed(true)
                .journalCompletenessPct(BigDecimal.ZERO.setScale(4))
                .overallQualityScore(new BigDecimal("80.00"))
                .evaluatedAtUtc(oldBase.plusSeconds(i))
                .build());
        }
        dataQualitySnapshotRepository.saveAllAndFlush(seeded);
        assertThat(dataQualitySnapshotRepository.countByTradingAccountId(fxA.accountId)).isEqualTo(53L);

        // Trigger refresh -> prunes account A back to exactly 50, leaves account B untouched, preserves pinnedRefreshedAt
        mockMvc.perform(post("/api/v1/intelligence/accounts/" + fxA.accountId + "/refresh")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fxA.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.recentSnapshots.length()").value(10));

        assertThat(dataQualitySnapshotRepository.countByTradingAccountId(fxA.accountId)).isEqualTo(50L);
        assertThat(dataQualitySnapshotRepository.countByTradingAccountId(fxB.accountId)).isEqualTo(1L);

        FactDailyTradingMetric afterRefresh = factDailyTradingMetricRepository
            .findAllByTradingAccountIdOrderByTradeDateLocalAsc(fxA.accountId)
            .get(0);
        assertThat(afterRefresh.getRefreshedAtUtc()).isEqualTo(pinnedRefreshedAt);
    }

    @Test
    void postCommitListenerDoesNotLeakUnexpectedRollbackExceptionWhenGoldMartFails() {
        String missingAccountId = "00000000-0000-0000-0000-000000000000";
        String missingTradeId = "00000000-0000-0000-0000-000000000001";

        // Both @Transactional(REQUIRES_NEW) listener entrypoints must swallow GoldMartService runtime exceptions
        // and mark their local TransactionStatus rollback-only without leaking UnexpectedRollbackException
        assertThatCode(() -> goldMartRefreshEventListener.onTradesNormalized(
            new TradesNormalizedEvent(missingAccountId, 1)
        )).doesNotThrowAnyException();

        assertThatCode(() -> goldMartRefreshEventListener.onTradeJournalUpdated(
            new TradeJournalUpdatedEvent(missingAccountId, missingTradeId)
        )).doesNotThrowAnyException();

        // End-to-end AFTER_COMMIT publication through TransactionTemplate must also commit cleanly without leaking
        assertThatCode(() -> transactionTemplate.executeWithoutResult(status ->
            eventPublisher.publishEvent(new TradeJournalUpdatedEvent(missingAccountId, missingTradeId))
        )).doesNotThrowAnyException();
    }

    private long brokerTimeMs(String utcIso) {
        return Instant.parse(utcIso).toEpochMilli() + SERVER_OFFSET_MS;
    }

    private AccountFixture provisionAccount(
        String email,
        String accountName,
        String mt5Server,
        String mt5Login,
        String timezone,
        String initialBalance
    ) throws Exception {
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", email,
                    "password", "IntelPass!2026",
                    "fullName", "Intel Tester"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String jwt = readJson(reg).get("accessToken").asText();

        MvcResult accRes = mockMvc.perform(post("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "accountName", accountName,
                    "brokerName", "IC Markets",
                    "mt5Server", mt5Server,
                    "mt5Login", mt5Login,
                    "accountType", "DEMO",
                    "sourceType", "MT5_SYNC",
                    "currency", "USD",
                    "timezone", timezone,
                    "initialBalance", initialBalance
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String accountId = readJson(accRes).get("id").asText();

        MvcResult connRes = mockMvc.perform(post("/api/v1/mt5/connections")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "tradingAccountId", accountId,
                    "initialImportDays", 90
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String eaToken = readJson(connRes).get("integrationToken").asText();
        return new AccountFixture(jwt, accountId, eaToken);
    }

    private void postBatch(String eaToken, String server, String login, List<Map<String, Object>> deals) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("mt5Server", server);
        payload.put("mt5Login", login);
        payload.put("serverUtcOffsetSec", SERVER_UTC_OFFSET_SEC);
        payload.put("accountMarginMode", "HEDGING");
        payload.put("eaVersion", "1.0.1");
        payload.put("deals", deals);

        mockMvc.perform(post("/api/v1/mt5/sync/batches")
                .header("X-Integration-Token", eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(payload)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.rejectedCount").value(0));
    }

    private Map<String, Object> deal(
        String ticket,
        String order,
        String position,
        String symbol,
        String dealType,
        String entryType,
        String volume,
        String price,
        String profit,
        String commission,
        String swap,
        String fee,
        long dealTimeMsc
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("externalDealTicket", ticket);
        map.put("externalOrderTicket", order);
        map.put("externalPositionId", position);
        map.put("symbol", symbol);
        map.put("dealType", dealType);
        map.put("entryType", entryType);
        map.put("volume", volume);
        map.put("price", price);
        map.put("profit", profit);
        map.put("commission", commission);
        map.put("swap", swap);
        map.put("fee", fee);
        map.put("dealTimeMsc", dealTimeMsc);
        map.put("magicNumber", "0");
        map.put("comment", "intel it");
        return map;
    }

    private JsonNode readJson(MvcResult res) throws Exception {
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private record AccountFixture(String jwt, String accountId, String eaToken) {
    }
}
