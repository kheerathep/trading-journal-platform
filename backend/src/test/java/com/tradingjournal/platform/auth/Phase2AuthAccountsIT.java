package com.tradingjournal.platform.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.common.util.TokenHashUtil;
import com.tradingjournal.platform.config.AppSecurityProperties;
import com.tradingjournal.platform.mt5.EaTokenAuthenticationFilter;
import com.tradingjournal.platform.mt5.Mt5Integration;
import com.tradingjournal.platform.mt5.Mt5IntegrationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class Phase2AuthAccountsIT {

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
    private ApplicationContext applicationContext;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TradingAccountRepository tradingAccountRepository;

    @Autowired
    private Mt5IntegrationRepository mt5IntegrationRepository;

    @Autowired
    private LoginThrottleService loginThrottleService;

    @Autowired
    private TokenHashUtil tokenHashUtil;

    @Autowired
    private AppSecurityProperties securityProperties;

    @BeforeEach
    void cleanDatabase() {
        loginThrottleService.clearAll();
        mt5IntegrationRepository.deleteAll();
        tradingAccountRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void authFiltersAreNotRegisteredAsGlobalSpringBeans() {
        assertThat(applicationContext.getBeansOfType(EaTokenAuthenticationFilter.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(JwtAuthenticationFilter.class)).isEmpty();
    }

    @Test
    void authRegisterLoginMeAndLoginThrottling() throws Exception {
        String registerPayload = objectMapper.writeValueAsString(Map.of(
            "email", "Trader.One@Example.com",
            "password", "SuperSecretPass!2026",
            "fullName", "Trader One"
        ));

        MvcResult regResult = mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(registerPayload))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.expiresInSeconds").value(7200))
            .andExpect(jsonPath("$.user.email").value("trader.one@example.com"))
            .andExpect(jsonPath("$.user.status").value("ACTIVE"))
            .andReturn();

        String jwt = readJson(regResult).get("accessToken").asText();
        assertThat(jwt).isNotBlank();

        // Duplicate email -> 409
        mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(registerPayload))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("EMAIL_ALREADY_REGISTERED"));

        // /me without JWT -> 401
        mockMvc.perform(get("/api/v1/auth/me"))
            .andExpect(status().isUnauthorized());

        // /me with valid JWT -> 200
        mockMvc.perform(get("/api/v1/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.email").value("trader.one@example.com"))
            .andExpect(jsonPath("$.fullName").value("Trader One"));

        // Login with valid credentials -> 200
        String validLogin = objectMapper.writeValueAsString(Map.of(
            "email", "trader.one@example.com",
            "password", "SuperSecretPass!2026"
        ));
        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(validLogin))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accessToken").isNotEmpty());

        // 5 failed logins -> 401; 6th -> 429 throttled
        String badLogin = objectMapper.writeValueAsString(Map.of(
            "email", "trader.one@example.com",
            "password", "WrongPassword123!"
        ));
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(badLogin))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_CREDENTIALS"));
        }

        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(badLogin))
            .andExpect(status().isTooManyRequests())
            .andExpect(jsonPath("$.errorCode").value("LOGIN_RATE_LIMITED"));
    }

    @Test
    void accountCrudValidatesTimezoneHashesLoginWithHmacAndKeepsAccountModeNull() throws Exception {
        String jwt = registerAndGetJwt("account.owner@example.com", "OwnerPass!2026", "Account Owner");

        // Invalid timezone -> 400
        mockMvc.perform(post("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "accountName", "Bad TZ Account",
                    "mt5Server", "ICMarketsSC-Demo",
                    "mt5Login", "50123456",
                    "timezone", "Mars/Olympus"
                ))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_TIMEZONE"));

        // Valid MT5_SYNC account -> 201
        MvcResult createResult = mockMvc.perform(post("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "accountName", "IC Markets Main",
                    "brokerName", "IC Markets",
                    "mt5Server", "ICMarketsSC-Demo",
                    "mt5Login", "50123456",
                    "accountType", "DEMO",
                    "sourceType", "MT5_SYNC",
                    "currency", "usd",
                    "timezone", "Asia/Bangkok",
                    "initialBalance", "10000.5000"
                ))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.mt5LoginMasked").value("****3456"))
            .andExpect(jsonPath("$.currency").value("USD"))
            .andExpect(jsonPath("$.timezone").value("Asia/Bangkok"))
            .andExpect(jsonPath("$.accountMode").doesNotExist())
            .andExpect(jsonPath("$.initialBalance").value("10000.5000"))
            .andReturn();

        String body = createResult.getResponse().getContentAsString();
        assertThat(body).doesNotContain("50123456");
        assertThat(body).doesNotContain("mt5LoginHash");

        String accountId = readJson(createResult).get("id").asText();
        TradingAccount persisted = tradingAccountRepository.findById(accountId).orElseThrow();
        String expectedHmac = tokenHashUtil.hmacSha256Hex("50123456", securityProperties.getMt5LoginPepper());
        String plainSha256 = tokenHashUtil.sha256Hex("50123456");
        assertThat(persisted.getMt5LoginHash()).isEqualTo(expectedHmac);
        assertThat(persisted.getMt5LoginHash()).isNotEqualTo(plainSha256);
        assertThat(persisted.getAccountMode()).isNull();

        // Duplicate (user, server, login) -> 409
        mockMvc.perform(post("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "accountName", "Duplicate MT5",
                    "mt5Server", "ICMarketsSC-Demo",
                    "mt5Login", "50123456",
                    "sourceType", "MT5_SYNC"
                ))))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("DUPLICATE_MT5_ACCOUNT"));

        // Manual account allows null mt5_server / mt5_login -> 201
        mockMvc.perform(post("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "accountName", "Manual Swing Book",
                    "sourceType", "MANUAL",
                    "timezone", "UTC"
                ))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.sourceType").value("MANUAL"));

        // Update timezone with invalid ZoneId -> 400
        mockMvc.perform(patch("/api/v1/accounts/" + accountId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("timezone", "Invalid/Zone"))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_TIMEZONE"));

        // Update valid timezone -> 200
        mockMvc.perform(patch("/api/v1/accounts/" + accountId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "accountName", "IC Markets Renamed",
                    "timezone", "America/New_York"
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accountName").value("IC Markets Renamed"))
            .andExpect(jsonPath("$.timezone").value("America/New_York"));
    }

    @Test
    void userBGets404OnUserAAccountsAndIntegrations() throws Exception {
        String jwtA = registerAndGetJwt("user.a@example.com", "UserAPass!2026", "User A");
        String jwtB = registerAndGetJwt("user.b@example.com", "UserBPass!2026", "User B");

        String accountAId = createMt5Account(jwtA, "User A Port", "ICMarkets-Live", "88001122");
        JsonNode connANode = createConnection(jwtA, accountAId);
        String integrationAId = connANode.get("connection").get("id").asText();

        // User B -> User A account endpoints all return 404 (never 403)
        mockMvc.perform(get("/api/v1/accounts/" + accountAId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB))
            .andExpect(status().isNotFound());

        mockMvc.perform(patch("/api/v1/accounts/" + accountAId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("accountName", "Hacked"))))
            .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/v1/accounts/" + accountAId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB))
            .andExpect(status().isNotFound());

        // User B -> User A MT5 integration endpoints all return 404 (never 403)
        mockMvc.perform(post("/api/v1/mt5/connections")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("tradingAccountId", accountAId))))
            .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/mt5/connections/account/" + accountAId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB))
            .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/mt5/connections/" + integrationAId + "/rotate")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB))
            .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/mt5/connections/" + integrationAId + "/revoke")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB))
            .andExpect(status().isNotFound());

        // User B list endpoints must not contain User A resources
        mockMvc.perform(get("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(get("/api/v1/mt5/connections")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void dualFilterChainIsolationTokenLifecycleDisabledUserArchivedAccountAndZeroSecretLogs(
        CapturedOutput capturedOutput
    ) throws Exception {
        String rawPassword = "NoLogPassword!987654";
        String jwt = registerAndGetJwt("ea.owner@example.com", rawPassword, "EA Owner");
        String accountId = createMt5Account(jwt, "EA Sync Account", "ICMarkets-Demo", "99112233");

        JsonNode created = createConnection(jwt, accountId);
        String token1 = created.get("integrationToken").asText();
        String integrationId = created.get("connection").get("id").asText();
        String tokenPrefix = created.get("connection").get("tokenPrefix").asText();

        assertThat(token1).hasSizeGreaterThanOrEqualTo(43);
        assertThat(tokenPrefix).isEqualTo(token1.substring(0, 8));

        Mt5Integration stored = mt5IntegrationRepository.findById(integrationId).orElseThrow();
        assertThat(stored.getTokenHash()).isEqualTo(tokenHashUtil.sha256Hex(token1));
        assertThat(stored.getTokenHash()).isNotEqualTo(token1);

        // 1. Valid EA token on /api/v1/mt5/sync/ping -> 200 bound to exact accountId
        mockMvc.perform(get("/api/v1/mt5/sync/ping")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, token1))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tradingAccountId").value(accountId))
            .andExpect(jsonPath("$.integrationId").value(integrationId));

        // 2. JWT on /api/v1/mt5/sync/** -> 401
        mockMvc.perform(get("/api/v1/mt5/sync/ping")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("EA_UNAUTHORIZED"));

        // 3. EA token on web APIs -> 401
        mockMvc.perform(get("/api/v1/accounts")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, token1))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/auth/me")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, token1))
            .andExpect(status().isUnauthorized());

        // 4. Rotate token -> old token immediately 401, new token 200
        MvcResult rotateResult = mockMvc.perform(post("/api/v1/mt5/connections/" + integrationId + "/rotate")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isOk())
            .andReturn();
        String token2 = readJson(rotateResult).get("integrationToken").asText();
        assertThat(token2).isNotEqualTo(token1);

        mockMvc.perform(get("/api/v1/mt5/sync/ping")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, token1))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/mt5/sync/ping")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, token2))
            .andExpect(status().isOk());

        // 5. Revoke token -> immediately 401
        mockMvc.perform(post("/api/v1/mt5/connections/" + integrationId + "/revoke")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.connectionStatus").value("REVOKED"));

        mockMvc.perform(get("/api/v1/mt5/sync/ping")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, token2))
            .andExpect(status().isUnauthorized());

        // Re-issue active token via rotate to test disabled user & archived account rejection
        MvcResult rotateAgain = mockMvc.perform(post("/api/v1/mt5/connections/" + integrationId + "/rotate")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isOk())
            .andReturn();
        String token3 = readJson(rotateAgain).get("integrationToken").asText();

        mockMvc.perform(get("/api/v1/mt5/sync/ping")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, token3))
            .andExpect(status().isOk());

        // 6. Disabled user -> both JWT and EA token rejected immediately with 401
        User owner = userRepository.findByEmailIgnoreCase("ea.owner@example.com").orElseThrow();
        owner.setStatus(User.Status.DISABLED);
        userRepository.saveAndFlush(owner);

        mockMvc.perform(get("/api/v1/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/mt5/sync/ping")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, token3))
            .andExpect(status().isUnauthorized());

        // Re-enable user, archive account -> EA token rejected immediately with 401
        owner.setStatus(User.Status.ACTIVE);
        userRepository.saveAndFlush(owner);

        mockMvc.perform(patch("/api/v1/accounts/" + accountId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("accountStatus", "ARCHIVED"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accountStatus").value("ARCHIVED"));

        mockMvc.perform(get("/api/v1/mt5/sync/ping")
                .header(EaTokenAuthenticationFilter.INTEGRATION_TOKEN_HEADER, token3))
            .andExpect(status().isUnauthorized());

        // 7. Zero secrets leaked into application logs
        String logs = capturedOutput.getAll();
        assertThat(logs).doesNotContain(rawPassword);
        assertThat(logs).doesNotContain(jwt);
        assertThat(logs).doesNotContain(token1);
        assertThat(logs).doesNotContain(token2);
        assertThat(logs).doesNotContain(token3);
    }

    @Test
    void corsAllowsConfiguredFrontendOriginAndBlocksForeignOrigin() throws Exception {
        mockMvc.perform(options("/api/v1/accounts")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"));

        mockMvc.perform(options("/api/v1/accounts")
                .header(HttpHeaders.ORIGIN, "https://evil.example.com")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
            .andExpect(status().isForbidden())
            .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    private String registerAndGetJwt(String email, String password, String fullName) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", email,
                    "password", password,
                    "fullName", fullName
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        return readJson(result).get("accessToken").asText();
    }

    private String createMt5Account(String jwt, String name, String server, String login) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "accountName", name,
                    "mt5Server", server,
                    "mt5Login", login,
                    "sourceType", "MT5_SYNC",
                    "timezone", "UTC"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        return readJson(result).get("id").asText();
    }

    private JsonNode createConnection(String jwt, String accountId) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/mt5/connections")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("tradingAccountId", accountId))))
            .andExpect(status().isCreated())
            .andReturn();
        return readJson(result);
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
