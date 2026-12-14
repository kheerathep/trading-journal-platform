package com.tradingjournal.platform.trade;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.auth.UserRepository;
import com.tradingjournal.platform.intelligence.DataQualitySnapshotRepository;
import com.tradingjournal.platform.intelligence.FactDailyTradingMetricRepository;
import com.tradingjournal.platform.mt5.EaTokenAuthenticationFilter;
import com.tradingjournal.platform.mt5.Mt5DealRepository;
import com.tradingjournal.platform.mt5.Mt5IntegrationRepository;
import com.tradingjournal.platform.risk.RiskAlertRepository;
import com.tradingjournal.platform.risk.RiskRuleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class TradeNormalizationServiceTest {

    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
        .withCommand("--default-time-zone=+00:00", "--character-set-server=utf8mb4", "--collation-server=utf8mb4_unicode_ci")
        .withEnv("TZ", "UTC");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TradeRepository tradeRepository;

    @Autowired
    private TradeDealAllocationRepository allocationRepository;

    @Autowired
    private Mt5DealRepository mt5DealRepository;

    @Autowired
    private Mt5IntegrationRepository mt5IntegrationRepository;

    @Autowired
    private TradingAccountRepository tradingAccountRepository;

    @Autowired
    private DataQualitySnapshotRepository dataQualitySnapshotRepository;

    @Autowired
    private FactDailyTradingMetricRepository factDailyTradingMetricRepository;

    @Autowired
    private RiskAlertRepository riskAlertRepository;

    @Autowired
    private RiskRuleRepository riskRuleRepository;

    @Autowired
    private UserRepository userRepository;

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
    void partialClosePnlCommissionSwapDepositCashFlowAndJournalPreservation() throws Exception {
        AccountFixture fx = provisionAccount("trader.norm@example.com", "ICMarketsSC-Demo", "50111111", "0.0000");

        // Batch 1: Deposit +10000 (BALANCE) + XAUUSD 0.50 IN + 0.20 partial OUT
        postBatch(fx.eaToken, "ICMarketsSC-Demo", "50111111", "HEDGING", List.of(
            deal("1001", null, null, null, "BALANCE", "NONE", "0.0000", "0.0000", "10000.0000", "0", "0", "0", 1795608000000L),
            deal("1002", "2002", "7001", "XAUUSD", "BUY", "IN", "0.5000", "2640.00000000", "0.0000", "-1.7500", "0.0000", "-0.2500", 1795611600000L),
            deal("1003", "2003", "7001", "XAUUSD", "SELL", "OUT", "0.2000", "2646.00000000", "120.0000", "-0.7000", "-0.5000", "-0.1000", 1795615200000L)
        ));

        Trade partial = tradeRepository.findByTradingAccountIdAndMt5PositionIdAndLegNo(fx.accountId, new BigInteger("7001"), 1)
            .orElseThrow();
        assertThat(partial.getStatus()).isEqualTo(Trade.Status.PARTIALLY_CLOSED);
        assertThat(partial.getOpenedVolume()).isEqualByComparingTo("0.5000");
        assertThat(partial.getClosedVolume()).isEqualByComparingTo("0.2000");
        assertThat(partial.getRemainingVolume()).isEqualByComparingTo("0.3000");

        // Trader edits journal fields while trade is partially closed
        String patchJournal = objectMapper.writeValueAsString(Map.of(
            "version", partial.getVersion(),
            "strategyTag", "Gold-Pullback",
            "emotionTag", "Calm",
            "mistakeTags", "early-partial",
            "journalNotes", "Took 40% at R1 resistance",
            "rating", 4,
            "initialRiskAmount", "200.0000"
        ));

        MvcResult patchRes = mockMvc.perform(patch("/api/v1/trades/" + partial.getId() + "/journal")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(patchJournal))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.strategyTag").value("Gold-Pullback"))
            .andExpect(jsonPath("$.journalNotes").value("Took 40% at R1 resistance"))
            .andReturn();

        long staleVersion = partial.getVersion();
        assertThat(readJson(patchRes).get("version").asLong()).isGreaterThan(staleVersion);

        // Stale version on PATCH journal must return 409 Conflict
        mockMvc.perform(patch("/api/v1/trades/" + partial.getId() + "/journal")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "version", staleVersion,
                    "strategyTag", "Overwritten"
                ))))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("OPTIMISTIC_LOCK_CONFLICT"));

        // Batch 2: Final 0.30 OUT on XAUUSD + losing GBPUSD trade + -2000 withdrawal (BALANCE)
        postBatch(fx.eaToken, "ICMarketsSC-Demo", "50111111", "HEDGING", List.of(
            deal("1004", "2004", "7001", "XAUUSD", "SELL", "OUT", "0.3000", "2649.00000000", "270.0000", "-1.0500", "-0.7500", "-0.1500", 1795618800000L),
            deal("1005", "2005", "7002", "GBPUSD", "SELL", "IN", "1.0000", "1.26500000", "0.0000", "-3.5000", "0.0000", "0.0000", 1795622400000L),
            deal("1006", "2006", "7002", "GBPUSD", "BUY", "OUT", "1.0000", "1.26700000", "-200.0000", "-3.5000", "0.0000", "0.0000", 1795626000000L),
            deal("1007", null, null, null, "BALANCE", "NONE", "0.0000", "0.0000", "-2000.0000", "0", "0", "0", 1795629600000L)
        ));

        // Verify XAUUSD closed PnL + weighted avg exit price + journal preserved after re-sync!
        // gross=390, comm=-3.50, swap=-1.25, fee=-0.50 -> net=384.7500; avgExit=(0.2*2646 + 0.3*2649)/0.5 = 2647.80000000
        Trade closedGold = tradeRepository.findById(partial.getId()).orElseThrow();
        assertThat(closedGold.getStatus()).isEqualTo(Trade.Status.CLOSED);
        assertThat(closedGold.getAvgExitPrice()).isEqualByComparingTo("2647.80000000");
        assertThat(closedGold.getRealizedGrossPnl()).isEqualByComparingTo("390.0000");
        assertThat(closedGold.getCommissionTotal()).isEqualByComparingTo("-3.5000");
        assertThat(closedGold.getSwapTotal()).isEqualByComparingTo("-1.2500");
        assertThat(closedGold.getFeeTotal()).isEqualByComparingTo("-0.5000");
        assertThat(closedGold.getRealizedNetPnl()).isEqualByComparingTo("384.7500");
        assertThat(closedGold.getRMultiple()).isEqualByComparingTo("1.9238"); // 384.75 / 200
        // Journal fields untouched!
        assertThat(closedGold.getStrategyTag()).isEqualTo("Gold-Pullback");
        assertThat(closedGold.getEmotionTag()).isEqualTo("Calm");
        assertThat(closedGold.getMistakeTags()).isEqualTo("early-partial");
        assertThat(closedGold.getJournalNotes()).isEqualTo("Took 40% at R1 resistance");
        assertThat(closedGold.getRating()).isEqualTo(4);

        // Verify Analytics: deposit/withdrawal excluded from win rate (1 win / 2 closed = 50%), included as CASH_FLOW in equity curve!
        mockMvc.perform(get("/api/v1/analytics/accounts/" + fx.accountId + "/summary")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalClosedTrades").value(2))
            .andExpect(jsonPath("$.winningTrades").value(1))
            .andExpect(jsonPath("$.losingTrades").value(1))
            .andExpect(jsonPath("$.winRatePct").value("50.0000"))
            .andExpect(jsonPath("$.netPnl").value("177.7500")) // 384.75 - 207.00
            .andExpect(jsonPath("$.totalNetCashFlow").value("8000.0000")) // +10000 - 2000
            .andExpect(jsonPath("$.currentEquity").value("8177.7500"));

        // Verify equity curve has 4 points: 2 CASH_FLOW + 2 TRADE, and -2000 withdrawal does not inflate maxDrawdownPct!
        // Peak after Gold trade = 10384.75; GBPUSD loss -207 -> 10177.75 -> DD = 207 / 10384.75 = 1.9933%
        mockMvc.perform(get("/api/v1/analytics/accounts/" + fx.accountId + "/equity-curve")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.points.length()").value(4))
            .andExpect(jsonPath("$.points[0].eventType").value("CASH_FLOW"))
            .andExpect(jsonPath("$.points[3].eventType").value("CASH_FLOW"))
            .andExpect(jsonPath("$.maxDrawdownPct").value("1.9933"));

        // Recompute twice -> identical rows & version preserved!
        long versionBeforeRecompute = closedGold.getVersion();
        int allocCountBefore = allocationRepository.findAllByTradeIdWithDealOrderByDealTimeAsc(closedGold.getId()).size();

        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/api/v1/accounts/" + fx.accountId + "/trades/recompute")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positionsRecomputed").value(2))
                .andExpect(jsonPath("$.totalTrades").value(2));
        }

        Trade afterRecompute = tradeRepository.findById(closedGold.getId()).orElseThrow();
        assertThat(afterRecompute.getVersion()).isEqualTo(versionBeforeRecompute);
        assertThat(afterRecompute.getStrategyTag()).isEqualTo("Gold-Pullback");
        assertThat(allocationRepository.findAllByTradeIdWithDealOrderByDealTimeAsc(closedGold.getId())).hasSize(allocCountBefore);
    }

    @Test
    void missingInDealMarksIncompleteAndExcludedFromAnalytics() throws Exception {
        AccountFixture fx = provisionAccount("trader.inc@example.com", "ICMarketsSC-Demo", "50222222", "10000.0000");

        // Exit-only deal (IN occurred before import window) + 1 normal closed winning trade
        postBatch(fx.eaToken, "ICMarketsSC-Demo", "50222222", "HEDGING", List.of(
            deal("2001", "3001", "8001", "EURUSD", "SELL", "OUT", "1.0000", "1.06000000", "150.0000", "-3.5000", "0.0000", "0.0000", 1795610000000L),
            deal("2002", "3002", "8002", "EURUSD", "BUY", "IN", "1.0000", "1.05000000", "0.0000", "-3.5000", "0.0000", "0.0000", 1795612000000L),
            deal("2003", "3003", "8002", "EURUSD", "SELL", "OUT", "1.0000", "1.05200000", "200.0000", "-3.5000", "0.0000", "0.0000", 1795614000000L)
        ));

        Trade incomplete = tradeRepository.findByTradingAccountIdAndMt5PositionIdAndLegNo(fx.accountId, new BigInteger("8001"), 1)
            .orElseThrow();
        assertThat(incomplete.getStatus()).isEqualTo(Trade.Status.INCOMPLETE);
        assertThat(incomplete.getOpenedAtUtc()).isNull();

        // Analytics excludes INCOMPLETE trade from winRate/netPnl and counts it separately
        mockMvc.perform(get("/api/v1/analytics/accounts/" + fx.accountId + "/summary")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalClosedTrades").value(1))
            .andExpect(jsonPath("$.incompleteTrades").value(1))
            .andExpect(jsonPath("$.winRatePct").value("100.0000"))
            .andExpect(jsonPath("$.netPnl").value("193.0000"));
    }

    @Test
    void outOfOrderBatchesProduceIdenticalTradeToInOrderBatches() throws Exception {
        AccountFixture inOrder = provisionAccount("inorder@example.com", "ICMarketsSC-Demo", "50333333", "10000.0000");
        AccountFixture outOfOrder = provisionAccount("outoforder@example.com", "ICMarketsSC-Demo", "50444444", "10000.0000");

        Map<String, Object> inDeal = deal("3001", "4001", "9001", "USDJPY", "BUY", "IN", "1.0000", "150.00000000", "0.0000", "-3.0000", "0.0000", "0.0000", 1795610000000L);
        Map<String, Object> out1 = deal("3002", "4002", "9001", "USDJPY", "SELL", "OUT", "0.4000", "150.50000000", "133.0000", "-1.2000", "-0.5000", "0.0000", 1795612000000L);
        Map<String, Object> out2 = deal("3003", "4003", "9001", "USDJPY", "SELL", "OUT", "0.6000", "151.00000000", "397.0000", "-1.8000", "-0.7000", "0.0000", 1795614000000L);

        // In-order: IN -> OUT1 -> OUT2
        postBatch(inOrder.eaToken, "ICMarketsSC-Demo", "50333333", "HEDGING", List.of(inDeal, out1, out2));

        // Out-of-order: OUT2 arrives first (INCOMPLETE), then OUT1, then IN arrives last!
        postBatch(outOfOrder.eaToken, "ICMarketsSC-Demo", "50444444", "HEDGING", List.of(out2));
        postBatch(outOfOrder.eaToken, "ICMarketsSC-Demo", "50444444", "HEDGING", List.of(out1));
        postBatch(outOfOrder.eaToken, "ICMarketsSC-Demo", "50444444", "HEDGING", List.of(inDeal));

        Trade tIn = tradeRepository.findByTradingAccountIdAndMt5PositionIdAndLegNo(inOrder.accountId, new BigInteger("9001"), 1).orElseThrow();
        Trade tOut = tradeRepository.findByTradingAccountIdAndMt5PositionIdAndLegNo(outOfOrder.accountId, new BigInteger("9001"), 1).orElseThrow();

        assertThat(tOut.getStatus()).isEqualTo(tIn.getStatus()).isEqualTo(Trade.Status.CLOSED);
        assertThat(tOut.getDirection()).isEqualTo(tIn.getDirection());
        assertThat(tOut.getAvgEntryPrice()).isEqualByComparingTo(tIn.getAvgEntryPrice());
        assertThat(tOut.getAvgExitPrice()).isEqualByComparingTo(tIn.getAvgExitPrice());
        assertThat(tOut.getRealizedGrossPnl()).isEqualByComparingTo(tIn.getRealizedGrossPnl());
        assertThat(tOut.getCommissionTotal()).isEqualByComparingTo(tIn.getCommissionTotal());
        assertThat(tOut.getSwapTotal()).isEqualByComparingTo(tIn.getSwapTotal());
        assertThat(tOut.getRealizedNetPnl()).isEqualByComparingTo(tIn.getRealizedNetPnl());
        assertThat(tOut.getOpenedAtUtc()).isEqualTo(tIn.getOpenedAtUtc());
        assertThat(tOut.getClosedAtUtc()).isEqualTo(tIn.getClosedAtUtc());
    }

    @Test
    void nettingInOutReversalSplitsIntoTwoLegsWithProportionalCommissionAllocation() throws Exception {
        AccountFixture fx = provisionAccount("netting@example.com", "ICMarketsSC-Netting", "50555555", "10000.0000");

        // Open 1.00 LONG, then SELL 1.50 INOUT -> closes 1.00 LONG (leg 1) and opens 0.50 SHORT (leg 2)
        // INOUT commission = -6.00 -> 2/3 (-4.00) to closing leg 1, 1/3 (-2.00) to opening leg 2
        // INOUT profit = 300.00, swap = -2.00 -> 100% to closing leg 1
        postBatch(fx.eaToken, "ICMarketsSC-Netting", "50555555", "NETTING", List.of(
            deal("4001", "5001", "99001", "EURUSD", "BUY", "IN", "1.0000", "1.05000000", "0.0000", "-4.0000", "0.0000", "0.0000", 1795610000000L),
            deal("4002", "5002", "99001", "EURUSD", "SELL", "INOUT", "1.5000", "1.05300000", "300.0000", "-6.0000", "-2.0000", "-0.6000", 1795615000000L)
        ));

        List<Trade> legs = tradeRepository.findAllByTradingAccountIdAndMt5PositionIdOrderByLegNoAsc(fx.accountId, new BigInteger("99001"));
        assertThat(legs).hasSize(2);

        Trade leg1 = legs.get(0);
        assertThat(leg1.getLegNo()).isEqualTo(1);
        assertThat(leg1.getDirection()).isEqualTo(Trade.Direction.LONG);
        assertThat(leg1.getStatus()).isEqualTo(Trade.Status.CLOSED);
        assertThat(leg1.getOpenedVolume()).isEqualByComparingTo("1.0000");
        assertThat(leg1.getClosedVolume()).isEqualByComparingTo("1.0000");
        assertThat(leg1.getRealizedGrossPnl()).isEqualByComparingTo("300.0000");
        assertThat(leg1.getCommissionTotal()).isEqualByComparingTo("-8.0000"); // -4.00 + -4.00
        assertThat(leg1.getSwapTotal()).isEqualByComparingTo("-2.0000");
        assertThat(leg1.getFeeTotal()).isEqualByComparingTo("-0.4000");
        assertThat(leg1.getRealizedNetPnl()).isEqualByComparingTo("289.6000");

        Trade leg2 = legs.get(1);
        assertThat(leg2.getLegNo()).isEqualTo(2);
        assertThat(leg2.getDirection()).isEqualTo(Trade.Direction.SHORT);
        assertThat(leg2.getStatus()).isEqualTo(Trade.Status.OPEN);
        assertThat(leg2.getOpenedVolume()).isEqualByComparingTo("0.5000");
        assertThat(leg2.getCommissionTotal()).isEqualByComparingTo("-2.0000");
        assertThat(leg2.getFeeTotal()).isEqualByComparingTo("-0.2000");
        assertThat(leg2.getRealizedGrossPnl()).isEqualByComparingTo(BigDecimal.ZERO);

        // Verify Trade Detail endpoint returns deal breakdown cleanly
        mockMvc.perform(get("/api/v1/trades/" + leg1.getId())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.deals.length()").value(2))
            .andExpect(jsonPath("$.deals[1].role").value("EXIT"))
            .andExpect(jsonPath("$.deals[1].volume").value("1.0000"));
    }

    @Test
    void initialDepositDeduplicatedWhenMatchingInitialBalanceAndCountsAreNumericAndJsonFloatRejected() throws Exception {
        // User enters initialBalance = 10000 AND MT5 sends initial BALANCE deposit +10000 before first trade
        AccountFixture fx = provisionAccount("dedupe.init@example.com", "ICMarketsSC-Demo", "50666666", "10000.0000");

        postBatch(fx.eaToken, "ICMarketsSC-Demo", "50666666", "HEDGING", List.of(
            deal("4501", null, null, null, "BALANCE", "NONE", "0.0000", "0.0000", "10000.0000", "0", "0", "0", 1795608000000L),
            deal("4502", "5502", "99102", "EURUSD", "BUY", "IN", "1.0000", "1.05000000", "0.0000", "-3.5000", "0.0000", "0.0000", 1795611600000L),
            deal("4503", "5503", "99102", "EURUSD", "SELL", "OUT", "1.0000", "1.05200000", "200.0000", "-3.5000", "0.0000", "0.0000", 1795615200000L)
        ));

        // Equity must be 10193.0000 (NOT 20193.0000!), startingBalance = 0.0000, counts numeric (not string)
        mockMvc.perform(get("/api/v1/analytics/accounts/" + fx.accountId + "/summary")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.currentEquity").value("10193.0000"))
            .andExpect(jsonPath("$.openTrades").isNumber())
            .andExpect(jsonPath("$.incompleteTrades").isNumber());

        mockMvc.perform(get("/api/v1/analytics/accounts/" + fx.accountId + "/equity-curve")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.startingBalance").value("0.0000"))
            .andExpect(jsonPath("$.currentEquity").value("10193.0000"));

        // Paged trade list uses JOIN FETCH + numeric totalElements
        MvcResult listRes = mockMvc.perform(get("/api/v1/trades")
                .param("accountId", fx.accountId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.totalElements").isNumber())
            .andReturn();

        Trade trade = tradeRepository.findAllByTradingAccountIdOrderByOpenedAtUtcAscIdAsc(fx.accountId).get(0);
        assertThat(readJson(listRes).get("content").get(0).get("id").asText()).isEqualTo(trade.getId());

        // Raw JSON float on initialRiskAmount must be rejected with 400
        String floatJournalPayload = """
            {
              "version": %d,
              "initialRiskAmount": 250.5
            }
            """.formatted(trade.getVersion());

        mockMvc.perform(patch("/api/v1/trades/" + trade.getId() + "/journal")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(floatJournalPayload))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("MALFORMED_REQUEST_BODY"));
    }

    private AccountFixture provisionAccount(String email, String server, String login, String initialBalance) throws Exception {
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", email,
                    "password", "NormTestPass!2026",
                    "fullName", "Norm Trader"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String jwt = readJson(reg).get("accessToken").asText();

        MvcResult acc = mockMvc.perform(post("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "accountName", "Account " + login,
                    "mt5Server", server,
                    "mt5Login", login,
                    "sourceType", "MT5_SYNC",
                    "timezone", "Asia/Bangkok",
                    "initialBalance", initialBalance
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String accountId = readJson(acc).get("id").asText();

        MvcResult conn = mockMvc.perform(post("/api/v1/mt5/connections")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("tradingAccountId", accountId))))
            .andExpect(status().isCreated())
            .andReturn();
        String eaToken = readJson(conn).get("integrationToken").asText();

        return new AccountFixture(jwt, accountId, eaToken);
    }

    private void postBatch(String eaToken, String server, String login, String mode, List<Map<String, Object>> deals) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mt5Server", server);
        body.put("mt5Login", login);
        body.put("serverUtcOffsetSec", 7200);
        body.put("accountMarginMode", mode);
        body.put("eaVersion", "1.0.1");
        body.put("deals", deals);

        mockMvc.perform(post("/api/v1/mt5/sync/batches")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)))
            .andExpect(status().isOk());
    }

    private Map<String, Object> deal(
        String ticket, String orderTicket, String positionId, String symbol,
        String dealType, String entryType, String volume, String price,
        String profit, String commission, String swap, String fee, long timeMsc
    ) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("externalDealTicket", ticket);
        d.put("externalOrderTicket", orderTicket);
        d.put("externalPositionId", positionId);
        d.put("symbol", symbol);
        d.put("dealType", dealType);
        d.put("entryType", entryType);
        d.put("volume", volume);
        d.put("price", price);
        d.put("profit", profit);
        d.put("commission", commission);
        d.put("swap", swap);
        d.put("fee", fee);
        d.put("magicNumber", "0");
        d.put("reason", "CLIENT");
        d.put("comment", "test");
        d.put("dealTimeMsc", timeMsc);
        return d;
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private record AccountFixture(String jwt, String accountId, String eaToken) {
    }
}
