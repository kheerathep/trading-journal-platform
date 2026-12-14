package com.tradingjournal.platform.risk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.ai.DiscordWebhookClient;
import com.tradingjournal.platform.auth.UserRepository;
import com.tradingjournal.platform.intelligence.DataQualitySnapshotRepository;
import com.tradingjournal.platform.intelligence.FactDailyTradingMetricRepository;
import com.tradingjournal.platform.mt5.EaTokenAuthenticationFilter;
import com.tradingjournal.platform.mt5.Mt5DealRepository;
import com.tradingjournal.platform.mt5.Mt5IntegrationRepository;
import com.tradingjournal.platform.trade.Trade;
import com.tradingjournal.platform.trade.TradeDealAllocationRepository;
import com.tradingjournal.platform.trade.TradeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "app.notifications.discord.webhook-url=https://discord.com/api/webhooks/1234567890/fake-placeholder-secret-token"
})
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class RiskRuleEngineServiceTest {

    private static final String TEST_WEBHOOK_URL =
        "https://discord.com/api/webhooks/1234567890/fake-placeholder-secret-token";

    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
        .withCommand("--default-time-zone=+00:00", "--character-set-server=utf8mb4", "--collation-server=utf8mb4_unicode_ci")
        .withEnv("TZ", "UTC");

    @MockBean
    private DiscordWebhookClient discordWebhookClient;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DataQualitySnapshotRepository dataQualitySnapshotRepository;

    @Autowired
    private FactDailyTradingMetricRepository factDailyTradingMetricRepository;

    @Autowired
    private RiskAlertRepository riskAlertRepository;

    @Autowired
    private RiskRuleRepository riskRuleRepository;

    @Autowired
    private TradeDealAllocationRepository allocationRepository;

    @Autowired
    private TradeRepository tradeRepository;

    @Autowired
    private Mt5DealRepository mt5DealRepository;

    @Autowired
    private Mt5IntegrationRepository mt5IntegrationRepository;

    @Autowired
    private TradingAccountRepository tradingAccountRepository;

    @Autowired
    private UserRepository userRepository;

    @BeforeEach
    void cleanDb() {
        reset(discordWebhookClient);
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
    @SuppressWarnings("unchecked")
    void dailyLossBreachCreatesExactlyOneAlertAndOneDiscordWebhookAndSecondSyncSameDayDoesNotDuplicate(
        CapturedOutput capturedOutput
    ) throws Exception {
        AccountFixture fx = provisionAccount("risk.daily@example.com", "ICMarketsSC-Demo", "60111111", "Asia/Bangkok", "10000.0000");

        // Reject raw JSON float in thresholdValue (must be JSON string)
        String floatRulePayload = """
            {
              "ruleType": "MAX_DAILY_LOSS_AMT",
              "thresholdValue": 400.5
            }
            """;
        mockMvc.perform(post("/api/v1/risk/accounts/" + fx.accountId + "/rules")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(floatRulePayload))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("MALFORMED_REQUEST_BODY"));

        // Reject webhook URLs stored in notifyChannels
        mockMvc.perform(post("/api/v1/risk/accounts/" + fx.accountId + "/rules")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "ruleType", "MAX_DAILY_LOSS_AMT",
                    "thresholdValue", "400.0000",
                    "notifyChannels", "https://discord.com/api/webhooks/leak"
                ))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_NOTIFY_CHANNELS"));

        // Create MAX_DAILY_LOSS_AMT = 400.0000
        mockMvc.perform(post("/api/v1/risk/accounts/" + fx.accountId + "/rules")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "ruleType", "MAX_DAILY_LOSS_AMT",
                    "thresholdValue", "400.0000",
                    "warningRatio", "0.8000",
                    "notifyChannels", "DISCORD"
                ))))
            .andExpect(status().isCreated());

        // Sync a losing trade closing on 2026-11-26 in Asia/Bangkok (-457.0000 net -> breaches 400.0000)
        // 1795633200000 ms broker (+7200s) -> 2026-11-25T17:00:00Z = 2026-11-26T00:00:00+07:00 (Asia/Bangkok!)
        postBatch(fx.eaToken, "ICMarketsSC-Demo", "60111111", List.of(
            deal("5001", "6001", "77001", "GBPUSD", "SELL", "IN", "1.0000", "1.2650", "0", "-3.50", "0", "0", 1795629600000L),
            deal("5002", "6002", "77001", "GBPUSD", "BUY", "OUT", "1.0000", "1.2695", "-450.00", "-3.50", "0", "0", 1795633200000L)
        ));

        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(discordWebhookClient, timeout(3000).times(1)).postWebhook(eq(TEST_WEBHOOK_URL), payloadCaptor.capture());

        Map<String, Object> discordPayload = payloadCaptor.getValue();
        assertThat(discordPayload.get("allowed_mentions")).isEqualTo(Map.of("parse", List.of()));
        assertThat(discordPayload.get("content").toString()).contains("MAX_DAILY_LOSS_AMT");

        // Wait briefly for async delivery_status update to commit
        waitUntilDeliveryStatus(fx.accountId, RiskAlert.DeliveryStatus.SENT);

        List<RiskAlert> alerts = riskAlertRepository.findAllByTradingAccountIdOrderByTriggeredAtUtcDesc(fx.accountId);
        assertThat(alerts).hasSize(1);
        RiskAlert alert = alerts.get(0);
        assertThat(alert.getSeverity()).isEqualTo(RiskAlert.Severity.CRITICAL);
        assertThat(alert.getPeriodKey()).isEqualTo("DAILY:2026-11-26");
        assertThat(alert.getObservedValue()).isEqualByComparingTo("457.0000");
        assertThat(alert.getAiSummary()).isNotBlank().contains("Risk Alert Summary");
        assertThat(alert.getDeliveryStatus()).isEqualTo(RiskAlert.DeliveryStatus.SENT);
        assertThat(alert.getDeliveryAttempts()).isEqualTo(1);

        // Second sync in the SAME Asia/Bangkok day (-100 more) must NOT create a duplicate alert or second webhook call
        postBatch(fx.eaToken, "ICMarketsSC-Demo", "60111111", List.of(
            deal("5003", "6003", "77002", "EURUSD", "BUY", "IN", "1.0000", "1.0500", "0", "-3.50", "0", "0", 1795636800000L),
            deal("5004", "6004", "77002", "EURUSD", "SELL", "OUT", "1.0000", "1.0490", "-100.00", "-3.50", "0", "0", 1795640400000L)
        ));

        Thread.sleep(200);
        assertThat(riskAlertRepository.findAllByTradingAccountIdOrderByTriggeredAtUtcDesc(fx.accountId)).hasSize(1);
        verify(discordWebhookClient, times(1)).postWebhook(anyString(), anyMap());

        // Webhook secret URL must never appear in application logs
        assertThat(capturedOutput.getAll()).doesNotContain(TEST_WEBHOOK_URL);
    }

    @Test
    void consecutiveLossesWarningThenCriticalAndWebhookFailureStillCommitsAlert() throws Exception {
        doThrow(new RuntimeException("Simulated Discord 500 on " + TEST_WEBHOOK_URL))
            .when(discordWebhookClient).postWebhook(anyString(), anyMap());

        AccountFixture fx = provisionAccount("risk.streak@example.com", "ICMarketsSC-Demo", "60222222", "UTC", "10000.0000");

        // Consecutive losses limit = 2 (warning at 0.50 -> 1 loss triggers WARNING; 2nd loss triggers CRITICAL)
        mockMvc.perform(post("/api/v1/risk/accounts/" + fx.accountId + "/rules")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "ruleType", "MAX_CONSECUTIVE_LOSSES",
                    "thresholdValue", "2.0000",
                    "warningRatio", "0.5000",
                    "notifyChannels", "DISCORD"
                ))))
            .andExpect(status().isCreated());

        // Batch 1: 1 losing trade -> triggers WARNING alert (50% of 2) even though webhook fails!
        postBatch(fx.eaToken, "ICMarketsSC-Demo", "60222222", List.of(
            deal("6001", "7001", "88001", "EURUSD", "BUY", "IN", "0.50", "1.0500", "0", "-1.00", "0", "0", 1795610000000L),
            deal("6002", "7002", "88001", "EURUSD", "SELL", "OUT", "0.50", "1.0480", "-100.00", "-1.00", "0", "0", 1795611000000L)
        ));

        verify(discordWebhookClient, timeout(3000).times(3)).postWebhook(eq(TEST_WEBHOOK_URL), anyMap());
        waitUntilDeliveryStatus(fx.accountId, RiskAlert.DeliveryStatus.FAILED);

        List<Trade> afterFirst = tradeRepository.findAllByTradingAccountIdAndStatusOrderByClosedAtUtcAscIdAsc(
            fx.accountId, Trade.Status.CLOSED
        );
        assertThat(afterFirst).hasSize(1);
        String firstLosingTradeId = afterFirst.get(0).getId();

        List<RiskAlert> warnings = riskAlertRepository.findAllByTradingAccountIdOrderByTriggeredAtUtcDesc(fx.accountId);
        assertThat(warnings).hasSize(1);
        RiskAlert warningAlert = warnings.get(0);
        assertThat(warningAlert.getSeverity()).isEqualTo(RiskAlert.Severity.WARNING);
        assertThat(warningAlert.getAlertType()).isEqualTo("WARNING");
        assertThat(warningAlert.getObservedValue()).isEqualByComparingTo("1.0000");
        assertThat(warningAlert.getThresholdValue()).isEqualByComparingTo("1.0000");
        assertThat(warningAlert.getPeriodKey()).isEqualTo("STREAK:" + firstLosingTradeId);
        assertThat(warningAlert.getDeliveryStatus()).isEqualTo(RiskAlert.DeliveryStatus.FAILED);
        assertThat(warningAlert.getDeliveryAttempts()).isEqualTo(3);

        // Batch 2: 2nd consecutive loss -> escalates SAME streak to CRITICAL alert!
        postBatch(fx.eaToken, "ICMarketsSC-Demo", "60222222", List.of(
            deal("6003", "7003", "88002", "EURUSD", "BUY", "IN", "0.50", "1.0500", "0", "-1.00", "0", "0", 1795612000000L),
            deal("6004", "7004", "88002", "EURUSD", "SELL", "OUT", "0.50", "1.0480", "-100.00", "-1.00", "0", "0", 1795613000000L)
        ));

        verify(discordWebhookClient, timeout(3000).times(6)).postWebhook(eq(TEST_WEBHOOK_URL), anyMap());
        waitUntilDeliveryStatus(fx.accountId, RiskAlert.DeliveryStatus.FAILED);

        List<RiskAlert> alerts = riskAlertRepository.findAllByTradingAccountIdOrderByTriggeredAtUtcDesc(fx.accountId);
        assertThat(alerts).hasSize(2);
        RiskAlert criticalAlert = alerts.stream()
            .filter(a -> a.getSeverity() == RiskAlert.Severity.CRITICAL)
            .findFirst()
            .orElseThrow();
        assertThat(criticalAlert.getPeriodKey()).isEqualTo("STREAK:" + firstLosingTradeId);
        assertThat(criticalAlert.getObservedValue()).isEqualByComparingTo("2.0000");
        assertThat(criticalAlert.getThresholdValue()).isEqualByComparingTo("2.0000");
        assertThat(criticalAlert.getDeliveryStatus()).isEqualTo(RiskAlert.DeliveryStatus.FAILED);
        assertThat(criticalAlert.getDeliveryAttempts()).isEqualTo(3);
        assertThat(criticalAlert.getLastDeliveryError()).doesNotContain(TEST_WEBHOOK_URL);
        assertThat(criticalAlert.getAiSummary()).isNotBlank();
    }

    @Test
    void day1MaxDailyLossPctUsesInitialDepositOpeningBalanceEvenWhenDeduplicatedOnDay1() throws Exception {
        AccountFixture fx = provisionAccount("risk.day1pct@example.com", "ICMarketsSC-Demo", "60999999", "Asia/Bangkok", "10000.0000");

        mockMvc.perform(post("/api/v1/risk/accounts/" + fx.accountId + "/rules")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "ruleType", "MAX_DAILY_LOSS_PCT",
                    "thresholdValue", "2.5000",
                    "notifyChannels", "IN_APP"
                ))))
            .andExpect(status().isCreated());

        // Day 1 in Asia/Bangkok (2026-11-25 17:00 ICT deposit + 20:00 ICT -300 trade = 3.0000% loss >= 2.5000%)
        // Note: serverUtcOffsetSec=7200 in helper, so pass broker msc = utcMsc + 7_200_000L
        long offsetMsc = 7_200_000L;
        long depositUtc = java.time.Instant.parse("2026-11-25T10:00:00Z").toEpochMilli() + offsetMsc;
        long entryUtc = java.time.Instant.parse("2026-11-25T12:00:00Z").toEpochMilli() + offsetMsc;
        long exitUtc = java.time.Instant.parse("2026-11-25T13:00:00Z").toEpochMilli() + offsetMsc;

        Map<String, Object> depositDeal = new LinkedHashMap<>();
        depositDeal.put("externalDealTicket", "6100");
        depositDeal.put("externalOrderTicket", null);
        depositDeal.put("externalPositionId", null);
        depositDeal.put("symbol", null);
        depositDeal.put("dealType", "BALANCE");
        depositDeal.put("entryType", "NONE");
        depositDeal.put("volume", "0.0000");
        depositDeal.put("price", "0.00000000");
        depositDeal.put("profit", "10000.0000");
        depositDeal.put("commission", "0.0000");
        depositDeal.put("swap", "0.0000");
        depositDeal.put("fee", "0.0000");
        depositDeal.put("magicNumber", "0");
        depositDeal.put("reason", "OTHER");
        depositDeal.put("comment", "Initial deposit");
        depositDeal.put("dealTimeMsc", depositUtc);

        postBatch(fx.eaToken, "ICMarketsSC-Demo", "60999999", List.of(
            depositDeal,
            deal("6101", "7101", "88101", "EURUSD", "BUY", "IN", "1.00", "1.1000", "0", "0", "0", "0", entryUtc),
            deal("6102", "7102", "88101", "EURUSD", "SELL", "OUT", "1.00", "1.0970", "-300.00", "0", "0", "0", exitUtc)
        ));

        List<RiskAlert> alerts = riskAlertRepository.findAllByTradingAccountIdOrderByTriggeredAtUtcDesc(fx.accountId);
        assertThat(alerts).hasSize(1);
        RiskAlert alert = alerts.get(0);
        assertThat(alert.getSeverity()).isEqualTo(RiskAlert.Severity.CRITICAL);
        assertThat(alert.getPeriodKey()).isEqualTo("DAILY:2026-11-25");
        assertThat(alert.getObservedValue()).isEqualByComparingTo("3.0000");
    }

    @Test
    void ownershipEnforcementUserBGets404OnEveryPhase4Endpoint() throws Exception {
        AccountFixture userA = provisionAccount("owner.a@example.com", "ICMarketsSC-Demo", "60333333", "UTC", "10000.0000");
        AccountFixture userB = provisionAccount("foreign.b@example.com", "ICMarketsSC-Demo", "60444444", "UTC", "10000.0000");

        // Create a rule + trigger a trade & alert for User A
        MvcResult ruleRes = mockMvc.perform(post("/api/v1/risk/accounts/" + userA.accountId + "/rules")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userA.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "ruleType", "MAX_DAILY_LOSS_PCT",
                    "thresholdValue", "2.0000",
                    "notifyChannels", "IN_APP"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String ruleAId = readJson(ruleRes).get("id").asText();

        postBatch(userA.eaToken, "ICMarketsSC-Demo", "60333333", List.of(
            deal("7001", "8001", "99101", "XAUUSD", "BUY", "IN", "1.00", "2650.00", "0", "-3.50", "0", "0", 1795610000000L),
            deal("7002", "8002", "99101", "XAUUSD", "SELL", "OUT", "1.00", "2647.00", "-300.00", "-3.50", "0", "0", 1795615000000L)
        ));

        Trade tradeA = tradeRepository.findAllByTradingAccountIdOrderByOpenedAtUtcAscIdAsc(userA.accountId).get(0);
        RiskAlert alertA = riskAlertRepository.findAllByTradingAccountIdOrderByTriggeredAtUtcDesc(userA.accountId).get(0);

        // User A can call AI digest & acknowledge cleanly
        mockMvc.perform(post("/api/v1/ai/accounts/" + userA.accountId + "/digest")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userA.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mode").value("template"));

        mockMvc.perform(post("/api/v1/risk/alerts/" + alertA.getId() + "/acknowledge")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userA.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.alertStatus").value("ACKNOWLEDGED"));

        // User B -> ALL 14 Phase 4 endpoints targeting User A's resources MUST return 404 (never 403)
        mockMvc.perform(get("/api/v1/trades").param("accountId", userA.accountId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/trades/" + tradeA.getId())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(patch("/api/v1/trades/" + tradeA.getId() + "/journal")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("version", tradeA.getVersion(), "strategyTag", "Hijack"))))
            .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/accounts/" + userA.accountId + "/trades/recompute")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/analytics/accounts/" + userA.accountId + "/summary")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/analytics/accounts/" + userA.accountId + "/equity-curve")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/risk/accounts/" + userA.accountId + "/rules")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/risk/accounts/" + userA.accountId + "/rules")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "ruleType", "MAX_DAILY_LOSS_AMT",
                    "thresholdValue", "100.0000"
                ))))
            .andExpect(status().isNotFound());

        mockMvc.perform(patch("/api/v1/risk/rules/" + ruleAId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("active", false))))
            .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/v1/risk/rules/" + ruleAId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/risk/alerts").param("accountId", userA.accountId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/risk/alerts/" + alertA.getId() + "/acknowledge")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/ai/accounts/" + userA.accountId + "/digest")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt))
            .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/ai/accounts/" + userA.accountId + "/ask")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + userB.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("question", "Summarize losses"))))
            .andExpect(status().isNotFound());
    }

    private void waitUntilDeliveryStatus(String accountId, RiskAlert.DeliveryStatus expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3000L;
        while (System.currentTimeMillis() < deadline) {
            List<RiskAlert> alerts = riskAlertRepository.findAllByTradingAccountIdOrderByTriggeredAtUtcDesc(accountId);
            if (!alerts.isEmpty() && alerts.get(0).getDeliveryStatus() == expected) {
                return;
            }
            Thread.sleep(25);
        }
    }

    private AccountFixture provisionAccount(
        String email, String server, String login, String timezone, String initialBalance
    ) throws Exception {
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", email,
                    "password", "RiskTestPass!2026",
                    "fullName", "Risk Trader"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String jwt = readJson(reg).get("accessToken").asText();

        MvcResult acc = mockMvc.perform(post("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "accountName", "Risk Port " + login,
                    "mt5Server", server,
                    "mt5Login", login,
                    "sourceType", "MT5_SYNC",
                    "timezone", timezone,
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

    private void postBatch(String eaToken, String server, String login, List<Map<String, Object>> deals) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mt5Server", server);
        body.put("mt5Login", login);
        body.put("serverUtcOffsetSec", 7200);
        body.put("accountMarginMode", "HEDGING");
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
        d.put("reason", "SL");
        d.put("comment", "risk-test");
        d.put("dealTimeMsc", timeMsc);
        return d;
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private record AccountFixture(String jwt, String accountId, String eaToken) {
    }
}
