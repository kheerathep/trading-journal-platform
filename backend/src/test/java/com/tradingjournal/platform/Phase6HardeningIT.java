package com.tradingjournal.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.auth.UserRepository;
import com.tradingjournal.platform.intelligence.DataQualitySnapshotRepository;
import com.tradingjournal.platform.intelligence.FactDailyTradingMetricRepository;
import com.tradingjournal.platform.mt5.Mt5DealRepository;
import com.tradingjournal.platform.mt5.Mt5Integration;
import com.tradingjournal.platform.mt5.Mt5IntegrationRepository;
import com.tradingjournal.platform.risk.RiskAlert;
import com.tradingjournal.platform.risk.RiskAlertRepository;
import com.tradingjournal.platform.risk.RiskRuleRepository;
import com.tradingjournal.platform.trade.Trade;
import com.tradingjournal.platform.trade.TradeDealAllocationRepository;
import com.tradingjournal.platform.trade.TradeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase6HardeningIT {

    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0")
        .withDatabaseName("trading_journal_test")
        .withUsername("tj_user")
        .withPassword("tj_pass")
        .withCommand(
            "--default-time-zone=+00:00",
            "--character-set-server=utf8mb4",
            "--collation-server=utf8mb4_unicode_ci"
        );

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () ->
            mysql.getJdbcUrl() + "?useSSL=false&allowPublicKeyRetrieval=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
    }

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
    void journalOptimisticLockConflictReturns409AndEmptyStringsClearFields() throws Exception {
        AccountFixture fx = provisionAccount("journal.lock@example.com", "ICMarketsSC-Demo", "71000001", "UTC", "10000.0000");

        postBatch(fx.eaToken, "ICMarketsSC-Demo", "71000001", List.of(
            deal("81001", "91001", "771001", "EURUSD", "BUY", "IN", "1.00", "1.1000", "0", "-3.50", "0", "0", Instant.parse("2026-11-26T08:00:00Z").toEpochMilli()),
            deal("81002", "91002", "771001", "EURUSD", "SELL", "OUT", "1.00", "1.1020", "200.00", "-3.50", "0", "0", Instant.parse("2026-11-26T09:00:00Z").toEpochMilli())
        ));

        Trade trade = tradeRepository.findAllByTradingAccountIdOrderByOpenedAtUtcAscIdAsc(fx.accountId).get(0);
        String initialVersion = String.valueOf(trade.getVersion());

        // 1. Save journal annotations (v0 -> v1)
        MvcResult firstSave = mockMvc.perform(patch("/api/v1/trades/" + trade.getId() + "/journal")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "version", initialVersion,
                    "strategyTag", "London breakout",
                    "mistakeTags", "early-exit",
                    "journalNotes", "Clean setup on M15"
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.strategyTag").value("London breakout"))
            .andExpect(jsonPath("$.mistakeTags").value("early-exit"))
            .andExpect(jsonPath("$.journalNotes").value("Clean setup on M15"))
            .andReturn();
        String updatedVersion = readJson(firstSave).get("version").asText();
        assertThat(updatedVersion).isNotEqualTo(initialVersion);

        // 2. Stale version must return 409 OPTIMISTIC_LOCK_CONFLICT and never overwrite DB
        mockMvc.perform(patch("/api/v1/trades/" + trade.getId() + "/journal")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "version", initialVersion,
                    "strategyTag", "Stale overwrite"
                ))))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("OPTIMISTIC_LOCK_CONFLICT"));

        // 3. Clearing fields with empty strings ("") must persist null in DB
        mockMvc.perform(patch("/api/v1/trades/" + trade.getId() + "/journal")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "version", updatedVersion,
                    "strategyTag", "",
                    "mistakeTags", "",
                    "journalNotes", "   "
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.strategyTag").value(nullValue()))
            .andExpect(jsonPath("$.mistakeTags").value(nullValue()))
            .andExpect(jsonPath("$.journalNotes").value(nullValue()));

        Trade reloaded = tradeRepository.findById(trade.getId()).orElseThrow();
        assertThat(reloaded.getStrategyTag()).isNull();
        assertThat(reloaded.getMistakeTags()).isNull();
        assertThat(reloaded.getJournalNotes()).isNull();
    }

    @Test
    void riskRuleRejectsWebhookUrlInNotifyChannelsEnforces409DeleteGuardAndRespectsAccountLocalDayBoundary() throws Exception {
        // Asia/Bangkok is UTC+7: 2026-11-26 20:00 UTC (27 Nov 03:00 ICT) and 2026-11-27 02:00 UTC (27 Nov 09:00 ICT)
        // belong to DIFFERENT UTC dates but the SAME Asia/Bangkok local day (2026-11-27)!
        AccountFixture fx = provisionAccount("tz.risk@example.com", "ICMarketsSC-Demo", "71000002", "Asia/Bangkok", "10000.0000");

        // 1. Reject raw webhook URL inside notifyChannels (never persist secrets in DB)
        mockMvc.perform(post("/api/v1/risk/accounts/" + fx.accountId + "/rules")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "ruleType", "MAX_DAILY_LOSS_AMT",
                    "thresholdValue", "200.0000",
                    "notifyChannels", "https://discord.com/api/webhooks/123/secret"
                ))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_NOTIFY_CHANNELS"));

        // 2. Create two valid rules: daily loss $200 (will trigger alert) and streak 5 (unused, deletable)
        MvcResult dailyRuleRes = mockMvc.perform(post("/api/v1/risk/accounts/" + fx.accountId + "/rules")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "ruleType", "MAX_DAILY_LOSS_AMT",
                    "thresholdValue", "200.0000",
                    "notifyChannels", "IN_APP"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String dailyRuleId = readJson(dailyRuleRes).get("id").asText();

        MvcResult unusedRuleRes = mockMvc.perform(post("/api/v1/risk/accounts/" + fx.accountId + "/rules")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "ruleType", "MAX_CONSECUTIVE_LOSSES",
                    "thresholdValue", "5",
                    "notifyChannels", "IN_APP"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String unusedRuleId = readJson(unusedRuleRes).get("id").asText();

        // 3. Two -$120 trades across UTC midnight (same Asia/Bangkok local day 2026-11-27) -> total -$240 breaches $200 limit!
        postBatch(fx.eaToken, "ICMarketsSC-Demo", "71000002", List.of(
            deal("82001", "92001", "772001", "EURUSD", "BUY", "IN", "1.00", "1.1000", "0", "0", "0", "0", Instant.parse("2026-11-26T19:00:00Z").toEpochMilli()),
            deal("82002", "92002", "772001", "EURUSD", "SELL", "OUT", "1.00", "1.0988", "-120.00", "0", "0", "0", Instant.parse("2026-11-26T20:00:00Z").toEpochMilli()),
            deal("82003", "92003", "772002", "GBPUSD", "BUY", "IN", "1.00", "1.2700", "0", "0", "0", "0", Instant.parse("2026-11-27T01:00:00Z").toEpochMilli()),
            deal("82004", "92004", "772002", "GBPUSD", "SELL", "OUT", "1.00", "1.2688", "-120.00", "0", "0", "0", Instant.parse("2026-11-27T02:00:00Z").toEpochMilli())
        ));

        List<RiskAlert> alerts = riskAlertRepository.findAllByTradingAccountIdOrderByTriggeredAtUtcDesc(fx.accountId);
        assertThat(alerts).hasSize(1);
        assertThat(alerts.get(0).getPeriodKey()).isEqualTo("DAILY:2026-11-27");
        assertThat(alerts.get(0).getObservedValue()).isEqualByComparingTo("240.0000");

        // 4. Deleting a rule with historical alerts returns 409 RISK_RULE_HAS_ALERTS; pausing succeeds (200)
        mockMvc.perform(delete("/api/v1/risk/rules/" + dailyRuleId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("RISK_RULE_HAS_ALERTS"));

        mockMvc.perform(patch("/api/v1/risk/rules/" + dailyRuleId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("active", false))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.active").value(false));

        // 5. Deleting a rule with zero alerts succeeds with 204
        mockMvc.perform(delete("/api/v1/risk/rules/" + unusedRuleId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isNoContent());

        // 6. Monthly PnL Calendar respects Asia/Bangkok day boundary (both trades group onto 2026-11-27),
        // validates month range (400), and enforces IDOR (404 for foreign user)
        mockMvc.perform(get("/api/v1/analytics/accounts/" + fx.accountId + "/calendar")
                .param("year", "2026")
                .param("month", "11")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.timezone").value("Asia/Bangkok"))
            .andExpect(jsonPath("$.monthlyNetPnl").value("-240.0000"))
            .andExpect(jsonPath("$.totalClosedTrades").value(2))
            .andExpect(jsonPath("$.tradingDays").value(1))
            .andExpect(jsonPath("$.losingDays").value(1))
            .andExpect(jsonPath("$.days[0].date").value("2026-11-27"))
            .andExpect(jsonPath("$.days[0].netPnl").value("-240.0000"))
            .andExpect(jsonPath("$.days[0].tradeCount").value(2));

        mockMvc.perform(get("/api/v1/analytics/accounts/" + fx.accountId + "/calendar")
                .param("year", "2026")
                .param("month", "13")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_CALENDAR_PERIOD"));

        AccountFixture foreignUser = provisionAccount("foreign.cal@example.com", "ICMarketsSC-Demo", "71000099", "UTC", "1000.0000");
        mockMvc.perform(get("/api/v1/analytics/accounts/" + fx.accountId + "/calendar")
                .param("year", "2026")
                .param("month", "11")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + foreignUser.jwt))
            .andExpect(status().isNotFound());

        // 7. Live risk guardrail status endpoint computes today's loss, remaining allowance, losing streak, and enforces IDOR (404)
        long offsetMsc = 7_200_000L;
        ZoneId bkkZone = ZoneId.of("Asia/Bangkok");
        Instant todayNoonBkk = LocalDate.now(bkkZone).atTime(12, 0).atZone(bkkZone).toInstant();
        long todayInMs = todayNoonBkk.minusSeconds(60).toEpochMilli() + offsetMsc;
        long todayOutMs = todayNoonBkk.toEpochMilli() + offsetMsc;
        postBatch(fx.eaToken, "ICMarketsSC-Demo", "71000002", List.of(
            deal("82011", "92011", "772011", "EURUSD", "BUY", "IN", "1.00", "1.1000", "0", "0", "0", "0", todayInMs),
            deal("82012", "92012", "772011", "EURUSD", "SELL", "OUT", "1.00", "1.0990", "-100.00", "0", "0", "0", todayOutMs)
        ));

        mockMvc.perform(post("/api/v1/risk/accounts/" + fx.accountId + "/rules")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "ruleType", "MAX_CONSECUTIVE_LOSSES",
                    "thresholdValue", "3",
                    "warningRatio", "0.8000",
                    "notifyChannels", "IN_APP"
                ))))
            .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/risk/accounts/" + fx.accountId + "/status")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.todayRealizedNetPnl").value("-100.0000"))
            .andExpect(jsonPath("$.todayDailyLossAmt").value("100.0000"))
            .andExpect(jsonPath("$.todayClosedTrades").value(1))
            .andExpect(jsonPath("$.currentConsecutiveLosses").value(3))
            .andExpect(jsonPath("$.rules[0].ruleType").value("MAX_DAILY_LOSS_AMT"))
            .andExpect(jsonPath("$.rules[0].status").value("PAUSED"))
            .andExpect(jsonPath("$.rules[0].usedValue").value("100.0000"))
            .andExpect(jsonPath("$.rules[0].remainingValue").value("100.0000"))
            .andExpect(jsonPath("$.rules[1].ruleType").value("MAX_CONSECUTIVE_LOSSES"))
            .andExpect(jsonPath("$.rules[1].status").value("BREACHED"))
            .andExpect(jsonPath("$.rules[1].usedValue").value("3.0000"))
            .andExpect(jsonPath("$.rules[1].remainingValue").value("0.0000"));

        mockMvc.perform(get("/api/v1/risk/accounts/" + fx.accountId + "/status")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + foreignUser.jwt))
            .andExpect(status().isNotFound());
    }

    @Test
    void actuatorHealthAndOpenApiDocsArePubliclyReachableAndWellFormed() throws Exception {
        mockMvc.perform(get("/actuator/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"));

        MvcResult apiDocs = mockMvc.perform(get("/v3/api-docs"))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode spec = readJson(apiDocs);
        assertThat(spec.get("paths").has("/api/v1/auth/login")).isTrue();
        assertThat(spec.get("paths").has("/api/v1/mt5/sync/batches")).isTrue();
        assertThat(spec.get("paths").has("/api/v1/trades")).isTrue();
        assertThat(spec.get("paths").has("/api/v1/risk/alerts")).isTrue();
    }

    @Test
    void mt5IdentityLockDigitValidationPatchArchiveRevocationAndSyncPing() throws Exception {
        AccountFixture fx = provisionAccount("lock.test@example.com", "ICMarketsSC-Demo", "71000009", "UTC", "10000.0000");

        // 1. /api/v1/mt5/sync/ping with EA token returns 200; with JWT returns 401
        mockMvc.perform(get("/api/v1/mt5/sync/ping")
                .header("X-Integration-Token", fx.eaToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("OK"))
            .andExpect(jsonPath("$.tradingAccountId").value(fx.accountId));

        mockMvc.perform(get("/api/v1/mt5/sync/ping")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt))
            .andExpect(status().isUnauthorized());

        // 2. Non-numeric MT5 login is rejected with 400 VALIDATION_FAILED
        mockMvc.perform(post("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "accountName", "Bad Login Account",
                    "mt5Server", "ICMarketsSC-Demo",
                    "mt5Login", "not-digits-123",
                    "sourceType", "MT5_SYNC"
                ))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        // 3. Before any EA telemetry/deals, changing mt5Server/mt5Login and initialBalance via PATCH succeeds (200)
        mockMvc.perform(patch("/api/v1/accounts/" + fx.accountId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "mt5Server", "ICMarketsSC-Demo02",
                    "mt5Login", "71000010",
                    "initialBalance", "0.0000"
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mt5LoginMasked").value("****0010"))
            .andExpect(jsonPath("$.initialBalance").value("0.0000"))
            .andExpect(jsonPath("$.currentBalance").value("0.0000"))
            .andExpect(jsonPath("$.currentEquity").value("0.0000"));

        // Negative initialBalance via PATCH must return 400 VALIDATION_FAILED
        mockMvc.perform(patch("/api/v1/accounts/" + fx.accountId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "initialBalance", "-10.0000"
                ))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        // 4. Sync heartbeat + deal -> once deals or accountMode exist, changing mt5Server/mt5Login returns 409 MT5_IDENTITY_LOCKED
        // and patching initialBalance updates baseline without overwriting EA live balance/equity
        mockMvc.perform(post("/api/v1/mt5/sync/heartbeat")
                .header("X-Integration-Token", fx.eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "mt5Server", "ICMarketsSC-Demo02",
                    "mt5Login", "71000010",
                    "balance", "1000.0000",
                    "equity", "853.0000",
                    "serverUtcOffsetSec", 7200,
                    "accountMarginMode", "HEDGING",
                    "eaVersion", "1.0.1"
                ))))
            .andExpect(status().isOk());

        postBatch(fx.eaToken, "ICMarketsSC-Demo02", "71000010", List.of(
            deal("83001", "93001", "773001", "EURUSD", "BUY", "IN", "0.50", "1.1000", "0", "-1.50", "0", "0", Instant.parse("2026-11-26T10:00:00Z").toEpochMilli())
        ));

        mockMvc.perform(patch("/api/v1/accounts/" + fx.accountId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "initialBalance", "250.0000"
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.initialBalance").value("250.0000"))
            .andExpect(jsonPath("$.currentBalance").value("1000.0000"))
            .andExpect(jsonPath("$.currentEquity").value("853.0000"));

        mockMvc.perform(patch("/api/v1/accounts/" + fx.accountId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "mt5Server", "Hijack-Broker"
                ))))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("MT5_IDENTITY_LOCKED"));

        // 5. PATCH setting accountStatus=ARCHIVED revokes integration token immediately (401 on subsequent EA sync)
        mockMvc.perform(patch("/api/v1/accounts/" + fx.accountId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + fx.jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "accountStatus", "ARCHIVED"
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accountStatus").value("ARCHIVED"));

        Mt5Integration integration = mt5IntegrationRepository.findByTradingAccountId(fx.accountId).orElseThrow();
        assertThat(integration.getConnectionStatus()).isEqualTo(Mt5Integration.ConnectionStatus.REVOKED);
        assertThat(integration.getTokenRevokedAtUtc()).isNotNull();

        mockMvc.perform(get("/api/v1/mt5/sync/ping")
                .header("X-Integration-Token", fx.eaToken))
            .andExpect(status().isUnauthorized());
    }

    private AccountFixture provisionAccount(
        String email,
        String mt5Server,
        String mt5Login,
        String timezone,
        String initialBalance
    ) throws Exception {
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", email,
                    "password", "HardeningPass!2026",
                    "fullName", "Hardening Tester"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String jwt = readJson(reg).get("accessToken").asText();

        MvcResult accRes = mockMvc.perform(post("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "accountName", "Account " + mt5Login,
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
        payload.put("serverUtcOffsetSec", 7200);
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
        map.put("comment", "phase6 test");
        return map;
    }

    private JsonNode readJson(MvcResult res) throws Exception {
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private record AccountFixture(String jwt, String accountId, String eaToken) {
    }
}
