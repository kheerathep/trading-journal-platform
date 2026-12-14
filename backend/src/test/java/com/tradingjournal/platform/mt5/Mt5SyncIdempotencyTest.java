package com.tradingjournal.platform.mt5;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.auth.UserRepository;
import com.tradingjournal.platform.intelligence.DataQualitySnapshotRepository;
import com.tradingjournal.platform.intelligence.FactDailyTradingMetricRepository;
import com.tradingjournal.platform.risk.RiskAlertRepository;
import com.tradingjournal.platform.risk.RiskRuleRepository;
import com.tradingjournal.platform.trade.TradeDealAllocationRepository;
import com.tradingjournal.platform.trade.TradeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@Import(Mt5SyncIdempotencyTest.EventRecorderConfig.class)
class Mt5SyncIdempotencyTest {

    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
        .withCommand("--default-time-zone=+00:00", "--character-set-server=utf8mb4", "--collation-server=utf8mb4_unicode_ci")
        .withEnv("TZ", "UTC");

    @TestConfiguration
    static class EventRecorderConfig {
        @Bean
        AfterCommitDealsEventRecorder afterCommitDealsEventRecorder() {
            return new AfterCommitDealsEventRecorder();
        }
    }

    static class AfterCommitDealsEventRecorder {
        private final List<DealsIngestedEvent> events = new CopyOnWriteArrayList<>();

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void onDealsIngested(DealsIngestedEvent event) {
            events.add(event);
        }

        List<DealsIngestedEvent> getEvents() {
            return events;
        }

        void clear() {
            events.clear();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Mt5DealRepository mt5DealRepository;

    @Autowired
    private TradeDealAllocationRepository tradeDealAllocationRepository;

    @Autowired
    private TradeRepository tradeRepository;

    @Autowired
    private DataQualitySnapshotRepository dataQualitySnapshotRepository;

    @Autowired
    private FactDailyTradingMetricRepository factDailyTradingMetricRepository;

    @Autowired
    private RiskAlertRepository riskAlertRepository;

    @Autowired
    private RiskRuleRepository riskRuleRepository;

    @Autowired
    private Mt5IntegrationRepository mt5IntegrationRepository;

    @Autowired
    private TradingAccountRepository tradingAccountRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AfterCommitDealsEventRecorder eventRecorder;

    private String accountId;
    private String integrationId;
    private String eaToken;

    @BeforeEach
    void setUpAccountAndIntegration() throws Exception {
        eventRecorder.clear();
        dataQualitySnapshotRepository.deleteAll();
        factDailyTradingMetricRepository.deleteAll();
        riskAlertRepository.deleteAll();
        riskRuleRepository.deleteAll();
        tradeDealAllocationRepository.deleteAll();
        tradeRepository.deleteAll();
        mt5DealRepository.deleteAll();
        mt5IntegrationRepository.deleteAll();
        tradingAccountRepository.deleteAll();
        userRepository.deleteAll();

        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "sync.tester@example.com",
                    "password", "SyncTesterPass!2026",
                    "fullName", "Sync Tester"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String jwt = readJson(reg).get("accessToken").asText();

        MvcResult acc = mockMvc.perform(post("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "accountName", "IC Markets Sync Demo",
                    "mt5Server", "ICMarketsSC-Demo",
                    "mt5Login", "50123456",
                    "sourceType", "MT5_SYNC",
                    "timezone", "Asia/Bangkok"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        accountId = readJson(acc).get("id").asText();

        MvcResult conn = mockMvc.perform(post("/api/v1/mt5/connections")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("tradingAccountId", accountId))))
            .andExpect(status().isCreated())
            .andReturn();
        JsonNode connJson = readJson(conn);
        eaToken = connJson.get("integrationToken").asText();
        integrationId = connJson.get("connection").get("id").asText();
    }

    @Test
    void replayingSameBatchIsIdempotentPreservesRowCountAndPublishesAfterCommitEventOnce(
        CapturedOutput capturedOutput
    ) throws Exception {
        Map<String, Object> batch = buildBatchPayload(
            "ICMarketsSC-Demo",
            "50123456",
            7200,
            "HEDGING",
            List.of(
                deal("900001", null, null, null, "BALANCE", "NONE", "0", "0", "10000.0000", "0", "0", "0", 1795608000000L),
                deal("900002", "800002", "700001", "EURUSD", "BUY", "IN", "1.0000", "1.05200000", "0.0000", "-3.5000", "0.0000", "0.0000", 1795611600100L),
                deal("900003", "800003", "700001", "EURUSD", "SELL", "OUT", "1.0000", "1.05450000", "250.0000", "-3.5000", "-1.2000", "0.0000", 1795615200250L)
            )
        );
        String json = objectMapper.writeValueAsString(batch);

        // First submission -> 3 inserted, 0 duplicate
        mockMvc.perform(post("/api/v1/mt5/sync/batches")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.insertedCount").value(3))
            .andExpect(jsonPath("$.duplicateCount").value(0))
            .andExpect(jsonPath("$.rejectedCount").value(0))
            .andExpect(jsonPath("$.validationErrors.length()").value(0))
            .andExpect(jsonPath("$.nextCursor.dealTimeMsc").value("1795615200250"))
            .andExpect(jsonPath("$.nextCursor.dealTicket").value("900003"));

        assertThat(mt5DealRepository.countByTradingAccountId(accountId)).isEqualTo(3L);
        assertThat(eventRecorder.getEvents()).hasSize(1);
        DealsIngestedEvent event = eventRecorder.getEvents().get(0);
        assertThat(event.tradingAccountId()).isEqualTo(accountId);
        assertThat(event.insertedCount()).isEqualTo(3);
        assertThat(event.affectedPositionIds()).containsExactly(new BigInteger("700001"));

        // Verify exact UTC conversion (broker time 1795615200250 - 7200s) and account_mode update
        TradingAccount account = tradingAccountRepository.findById(accountId).orElseThrow();
        assertThat(account.getAccountMode()).isEqualTo(TradingAccount.AccountMode.HEDGING);

        List<Mt5Deal> savedDeals = mt5DealRepository.findAllByTradingAccountIdOrderByDealTimeMscAscExternalDealTicketAsc(accountId);
        assertThat(savedDeals).hasSize(3);
        assertThat(savedDeals.get(0).isTradingDeal()).isFalse();
        assertThat(savedDeals.get(2).getDealTimeUtc())
            .isEqualTo(Instant.ofEpochMilli(1795615200250L - 7_200_000L));

        // Second identical submission -> 0 inserted, 3 duplicate, row count unchanged, no duplicate event
        mockMvc.perform(post("/api/v1/mt5/sync/batches")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.insertedCount").value(0))
            .andExpect(jsonPath("$.duplicateCount").value(3))
            .andExpect(jsonPath("$.rejectedCount").value(0))
            .andExpect(jsonPath("$.nextCursor.dealTimeMsc").value("1795615200250"))
            .andExpect(jsonPath("$.nextCursor.dealTicket").value("900003"));

        assertThat(mt5DealRepository.countByTradingAccountId(accountId)).isEqualTo(3L);
        assertThat(eventRecorder.getEvents()).hasSize(1);

        // EA raw token must never appear in logs
        assertThat(capturedOutput.getAll()).doesNotContain(eaToken);
    }

    @Test
    void intraBatchDuplicatesAndOlderOverlapBatchDoNotFailOrRewindCursor() throws Exception {
        // Batch 1 contains two copies of ticket 910002 inside the same payload
        String batch1 = objectMapper.writeValueAsString(buildBatchPayload(
            "ICMarketsSC-Demo",
            "50123456",
            7200,
            "ACCOUNT_MARGIN_MODE_RETAIL_NETTING",
            List.of(
                deal("910002", "810002", "710001", "XAUUSD", "BUY", "IN", "0.2000", "2640.00", "0", "-0.70", "0", "0", 1795700000000L),
                deal("910002", "810002", "710001", "XAUUSD", "BUY", "IN", "0.2000", "2640.00", "0", "-0.70", "0", "0", 1795700000000L)
            )
        ));

        mockMvc.perform(post("/api/v1/mt5/sync/batches")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(batch1))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.insertedCount").value(1))
            .andExpect(jsonPath("$.duplicateCount").value(1))
            .andExpect(jsonPath("$.nextCursor.dealTimeMsc").value("1795700000000"))
            .andExpect(jsonPath("$.nextCursor.dealTicket").value("910002"));

        TradingAccount account = tradingAccountRepository.findById(accountId).orElseThrow();
        assertThat(account.getAccountMode()).isEqualTo(TradingAccount.AccountMode.NETTING);

        // Batch 2 arrives with an older deal (out-of-order overlap backfill) -> inserts 1, cursor stays at 1795700000000
        String olderBatch = objectMapper.writeValueAsString(buildBatchPayload(
            "ICMarketsSC-Demo",
            "50123456",
            7200,
            null,
            List.of(
                deal("910001", "810001", "710000", "EURUSD", "SELL", "IN", "0.1000", "1.0500", "0", "-0.35", "0", "0", 1795600000000L)
            )
        ));

        mockMvc.perform(post("/api/v1/mt5/sync/batches")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(olderBatch))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.insertedCount").value(1))
            .andExpect(jsonPath("$.duplicateCount").value(0))
            .andExpect(jsonPath("$.nextCursor.dealTimeMsc").value("1795700000000"))
            .andExpect(jsonPath("$.nextCursor.dealTicket").value("910002"));

        assertThat(mt5DealRepository.countByTradingAccountId(accountId)).isEqualTo(2L);
    }

    @Test
    void partialValidationErrorsCappedAtTwentyWhileValidDealsIngest() throws Exception {
        List<Map<String, Object>> deals = new ArrayList<>();
        // 25 malformed deals (invalid decimal string for profit)
        for (int i = 0; i < 25; i++) {
            deals.add(deal(
                String.valueOf(920000 + i),
                "820000",
                "720000",
                "EURUSD",
                "BUY",
                "IN",
                "0.1000",
                "1.0500",
                "not-a-decimal",
                "0",
                "0",
                "0",
                1795710000000L + i
            ));
        }
        // Plus 2 valid deals (including max unsigned 64-bit ticket)
        deals.add(deal("18446744073709551615", "820100", "720100", "USDJPY", "BUY", "IN", "0.5000", "154.250", "0", "-1.50", "0", "0", 1795710005000L));
        deals.add(deal("18446744073709551614", "820101", "720100", "USDJPY", "SELL", "OUT", "0.5000", "154.750", "162.1000", "-1.50", "-0.25", "0", 1795710006000L));

        String payload = objectMapper.writeValueAsString(buildBatchPayload(
            "ICMarketsSC-Demo",
            "50123456",
            7200,
            "HEDGING",
            deals
        ));

        mockMvc.perform(post("/api/v1/mt5/sync/batches")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.insertedCount").value(2))
            .andExpect(jsonPath("$.duplicateCount").value(0))
            .andExpect(jsonPath("$.rejectedCount").value(25))
            .andExpect(jsonPath("$.validationErrors.length()").value(20))
            .andExpect(jsonPath("$.nextCursor.dealTicket").value("18446744073709551614"));

        assertThat(mt5DealRepository.countByTradingAccountId(accountId)).isEqualTo(2L);

        Mt5Integration integration = mt5IntegrationRepository.findById(integrationId).orElseThrow();
        assertThat(integration.getLastErrorCode()).isEqualTo("PARTIAL_BATCH_REJECTION");
        assertThat(integration.getLastErrorMessage()).contains("25 deal(s) rejected");
    }

    @Test
    void tradingDealsWithMissingPositionIdOrZeroVolumePriceAreRejectedAndAccountModeConflictReturns409() throws Exception {
        String payload = objectMapper.writeValueAsString(buildBatchPayload(
            "ICMarketsSC-Demo",
            "50123456",
            7200,
            "HEDGING",
            List.of(
                // Invalid trading deals -> rejected
                deal("950001", "850001", null, "EURUSD", "BUY", "IN", "0.1000", "1.0500", "0", "0", "0", "0", 1795800000000L),
                deal("950002", "850002", "0", "EURUSD", "BUY", "IN", "0.1000", "1.0500", "0", "0", "0", "0", 1795800001000L),
                deal("950003", "850003", "750003", "EURUSD", "BUY", "IN", "0.0000", "1.0500", "0", "0", "0", "0", 1795800002000L),
                deal("950004", "850004", "750004", "EURUSD", "BUY", "IN", "0.1000", "0.0000", "0", "0", "0", "0", 1795800003000L),
                // Valid BALANCE deal with "0" order/position -> accepted and normalized to null
                deal("950005", "0", "0", null, "BALANCE", "NONE", "0.0000", "0.0000", "500.0000", "0", "0", "0", 1795800004000L),
                // Valid trading deal -> accepted
                deal("950006", "850006", "750006", "EURUSD", "BUY", "IN", "0.2500", "1.0510", "0", "-0.88", "0", "0", 1795800005000L)
            )
        ));

        mockMvc.perform(post("/api/v1/mt5/sync/batches")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.insertedCount").value(2))
            .andExpect(jsonPath("$.rejectedCount").value(4))
            .andExpect(jsonPath("$.validationErrors.length()").value(4));

        List<Mt5Deal> stored = mt5DealRepository.findAllByTradingAccountIdOrderByDealTimeMscAscExternalDealTicketAsc(accountId);
        assertThat(stored).hasSize(2);
        Mt5Deal balanceDeal = stored.get(0);
        assertThat(balanceDeal.getDealType()).isEqualTo(Mt5Deal.DealType.BALANCE);
        assertThat(balanceDeal.getExternalOrderTicket()).isNull();
        assertThat(balanceDeal.getExternalPositionId()).isNull();

        // Attempting to switch HEDGING -> NETTING after trading deals exist must return 409
        String conflictingModeHeartbeat = objectMapper.writeValueAsString(Map.of(
            "mt5Server", "ICMarketsSC-Demo",
            "mt5Login", "50123456",
            "balance", "10500.0000",
            "equity", "10500.0000",
            "serverUtcOffsetSec", 7200,
            "accountMarginMode", "NETTING"
        ));

        mockMvc.perform(post("/api/v1/mt5/sync/heartbeat")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(conflictingModeHeartbeat))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("ACCOUNT_MODE_CONFLICT"));
    }

    @Test
    void batchExceedingHundredDealsAndRawJsonFloatMoneyAreRejectedWith400() throws Exception {
        // 101 deals -> 400
        List<Map<String, Object>> tooManyDeals = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            tooManyDeals.add(deal(
                String.valueOf(930000 + i),
                null,
                null,
                null,
                "BALANCE",
                "NONE",
                "0",
                "0",
                "1.00",
                "0",
                "0",
                "0",
                1795720000000L + i
            ));
        }

        mockMvc.perform(post("/api/v1/mt5/sync/batches")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(buildBatchPayload(
                    "ICMarketsSC-Demo", "50123456", 7200, "HEDGING", tooManyDeals
                ))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        // Raw JSON float in money field -> 400 MALFORMED_REQUEST_BODY (never allow double drift)
        String rawFloatJson = """
            {
              "mt5Server": "ICMarketsSC-Demo",
              "mt5Login": "50123456",
              "balance": 10000.55,
              "equity": "10000.55",
              "serverUtcOffsetSec": 7200,
              "accountMarginMode": "HEDGING"
            }
            """;

        mockMvc.perform(post("/api/v1/mt5/sync/heartbeat")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(rawFloatJson))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("MALFORMED_REQUEST_BODY"));
    }

    @Test
    void mismatchedMt5LoginOrServerIsRejectedWith403OnBatchAndHeartbeat() throws Exception {
        String wrongLoginHeartbeat = objectMapper.writeValueAsString(Map.of(
            "mt5Server", "ICMarketsSC-Demo",
            "mt5Login", "99999999",
            "balance", "10000.0000",
            "equity", "10000.0000",
            "serverUtcOffsetSec", 7200,
            "accountMarginMode", "HEDGING"
        ));

        mockMvc.perform(post("/api/v1/mt5/sync/heartbeat")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(wrongLoginHeartbeat))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("MT5_ACCOUNT_IDENTITY_MISMATCH"));

        String wrongServerBatch = objectMapper.writeValueAsString(buildBatchPayload(
            "WrongBroker-Live",
            "50123456",
            7200,
            "HEDGING",
            List.of(deal("940001", null, null, null, "BALANCE", "NONE", "0", "0", "100.00", "0", "0", "0", 1795730000000L))
        ));

        mockMvc.perform(post("/api/v1/mt5/sync/batches")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(wrongServerBatch))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("MT5_ACCOUNT_IDENTITY_MISMATCH"));

        assertThat(mt5DealRepository.countByTradingAccountId(accountId)).isEqualTo(0L);
    }

    @Test
    void heartbeatUpdatesBalanceEquityAccountModeAndIntegrationTelemetry() throws Exception {
        String heartbeatJson = objectMapper.writeValueAsString(Map.of(
            "mt5Server", "ICMarketsSC-Demo",
            "mt5Login", "50123456",
            "balance", "10450.2500",
            "equity", "10398.7500",
            "serverUtcOffsetSec", 10800,
            "accountMarginMode", "ACCOUNT_MARGIN_MODE_RETAIL_HEDGING",
            "eaVersion", "1.0.0"
        ));

        mockMvc.perform(post("/api/v1/mt5/sync/heartbeat")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, eaToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(heartbeatJson))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("OK"))
            .andExpect(jsonPath("$.tradingAccountId").value(accountId))
            .andExpect(jsonPath("$.accountMode").value("HEDGING"))
            .andExpect(jsonPath("$.initialImportDays").value(90));

        TradingAccount account = tradingAccountRepository.findById(accountId).orElseThrow();
        assertThat(account.getCurrentBalance()).isEqualByComparingTo(new BigDecimal("10450.2500"));
        assertThat(account.getCurrentEquity()).isEqualByComparingTo(new BigDecimal("10398.7500"));
        assertThat(account.getAccountMode()).isEqualTo(TradingAccount.AccountMode.HEDGING);

        Mt5Integration integration = mt5IntegrationRepository.findById(integrationId).orElseThrow();
        assertThat(integration.getConnectionStatus()).isEqualTo(Mt5Integration.ConnectionStatus.CONNECTED);
        assertThat(integration.getLastServerUtcOffsetSec()).isEqualTo(10800);
        assertThat(integration.getEaVersion()).isEqualTo("1.0.0");
        assertThat(integration.getLastHeartbeatAtUtc()).isNotNull();
    }

    private Map<String, Object> buildBatchPayload(
        String server,
        String login,
        int offsetSec,
        String marginMode,
        List<Map<String, Object>> deals
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("mt5Server", server);
        map.put("mt5Login", login);
        map.put("serverUtcOffsetSec", offsetSec);
        if (marginMode != null) {
            map.put("accountMarginMode", marginMode);
        }
        map.put("eaVersion", "1.0.0");
        map.put("deals", deals);
        return map;
    }

    private Map<String, Object> deal(
        String ticket,
        String orderTicket,
        String positionId,
        String symbol,
        String dealType,
        String entryType,
        String volume,
        String price,
        String profit,
        String commission,
        String swap,
        String fee,
        long timeMsc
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
        d.put("comment", "fixture");
        d.put("dealTimeMsc", timeMsc);
        return d;
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
