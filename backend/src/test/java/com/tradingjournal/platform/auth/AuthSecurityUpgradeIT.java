package com.tradingjournal.platform.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradingjournal.platform.common.exception.BusinessException;
import com.tradingjournal.platform.common.util.TokenHashUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "app.auth.dev-reset-preview-enabled=true")
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class AuthSecurityUpgradeIT {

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
    private UserRepository userRepository;

    @Autowired
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @Autowired
    private LoginThrottleService loginThrottleService;

    @Autowired
    private TotpUtil totpUtil;

    @Autowired
    private TokenHashUtil tokenHashUtil;

    @MockBean
    private GoogleTokenVerifier googleTokenVerifier;

    @BeforeEach
    void cleanDatabase() {
        loginThrottleService.clearAll();
        passwordResetTokenRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void strongPasswordPolicyEnforcedOnRegisterAndResetPassword() throws Exception {
        List<String> weakPasswords = List.of(
            "Ab1!xyz",           // < 8 chars
            "alllowercase1!",    // no uppercase
            "ALLUPPERCASE1!",    // no lowercase
            "NoNumbersHere!",    // no digit
            "NoSpecialChar123",  // no special char
            "Has Space!123A"     // contains whitespace
        );

        for (String weak : weakPasswords) {
            mockMvc.perform(post("/api/v1/auth/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(Map.of(
                        "email", "weak.policy@example.com",
                        "password", weak,
                        "fullName", "Weak Policy Tester"
                    ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));
        }

        // Valid strong password succeeds
        mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "strong.policy@example.com",
                    "password", "StrongDesk#2026!",
                    "fullName", "Strong Policy Tester"
                ))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.mfaRequired").value(false))
            .andExpect(jsonPath("$.user.authProvider").value("LOCAL"))
            .andExpect(jsonPath("$.user.totpEnabled").value(false));
    }

    @Test
    void totpTwoFactorFullLifecycleAndChallengeTokenIsolation(CapturedOutput capturedOutput) throws Exception {
        String password = "MfaTrader#2026!Pass";
        MvcResult registerResult = mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "mfa.trader@example.com",
                    "password", password,
                    "fullName", "MFA Trader"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String accessToken = readJson(registerResult).get("accessToken").asText();

        // 1. Initiate 2FA setup
        MvcResult setupResult = mockMvc.perform(post("/api/v1/auth/2fa/setup")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.issuer").value("Meridian Ledger"))
            .andExpect(jsonPath("$.setupToken").isNotEmpty())
            .andExpect(jsonPath("$.manualEntryKey").isNotEmpty())
            .andExpect(jsonPath("$.otpAuthUri").isNotEmpty())
            .andReturn();

        JsonNode setupJson = readJson(setupResult);
        String setupToken = setupJson.get("setupToken").asText();
        String manualEntryKey = setupJson.get("manualEntryKey").asText();
        assertThat(setupJson.get("otpAuthUri").asText()).startsWith("otpauth://totp/");

        // Setup token MUST NOT work as a Bearer ACCESS token
        mockMvc.perform(get("/api/v1/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + setupToken))
            .andExpect(status().isUnauthorized());

        // 2. Enable 2FA with wrong code -> 400
        String validCode = totpUtil.generateCodeAt(manualEntryKey, Instant.now());
        String wrongCode = validCode.equals("000000") ? "999999" : "000000";

        mockMvc.perform(post("/api/v1/auth/2fa/enable")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "setupToken", setupToken,
                    "code", wrongCode
                ))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_TOTP_CODE"));

        // 3. Enable 2FA with valid TOTP code -> 200
        mockMvc.perform(post("/api/v1/auth/2fa/enable")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "setupToken", setupToken,
                    "code", validCode
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totpEnabled").value(true));

        // Stored secret must be encrypted at rest
        User persisted = userRepository.findByEmailIgnoreCase("mfa.trader@example.com").orElseThrow();
        assertThat(persisted.isTotpEnabled()).isTrue();
        assertThat(persisted.getTotpSecretEncrypted()).isNotBlank();
        assertThat(persisted.getTotpSecretEncrypted()).doesNotContain(manualEntryKey);

        // 4. Login now returns MFA challenge instead of accessToken
        MvcResult challengeResult = mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "mfa.trader@example.com",
                    "password", password
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mfaRequired").value(true))
            .andExpect(jsonPath("$.mfaChallengeToken").isNotEmpty())
            .andExpect(jsonPath("$.accessToken").doesNotExist())
            .andReturn();

        String mfaChallengeToken = readJson(challengeResult).get("mfaChallengeToken").asText();

        // MFA challenge token MUST be rejected by protected endpoints
        mockMvc.perform(get("/api/v1/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + mfaChallengeToken))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/accounts")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + mfaChallengeToken))
            .andExpect(status().isUnauthorized());

        // 5. Verify 2FA login with wrong code -> 401
        mockMvc.perform(post("/api/v1/auth/login/2fa")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "mfaChallengeToken", mfaChallengeToken,
                    "code", wrongCode
                ))))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("INVALID_TOTP_CODE"));

        // 6. Verify 2FA login with valid code -> 200 + usable accessToken
        String loginCode = totpUtil.generateCodeAt(manualEntryKey, Instant.now());
        MvcResult verifyResult = mockMvc.perform(post("/api/v1/auth/login/2fa")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "mfaChallengeToken", mfaChallengeToken,
                    "code", loginCode
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mfaRequired").value(false))
            .andExpect(jsonPath("$.accessToken").isNotEmpty())
            .andExpect(jsonPath("$.user.totpEnabled").value(true))
            .andReturn();

        String postMfaJwt = readJson(verifyResult).get("accessToken").asText();
        mockMvc.perform(get("/api/v1/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + postMfaJwt))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.email").value("mfa.trader@example.com"));

        // 7. Disable 2FA with valid code
        String disableCode = totpUtil.generateCodeAt(manualEntryKey, Instant.now());
        mockMvc.perform(post("/api/v1/auth/2fa/disable")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + postMfaJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("code", disableCode))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totpEnabled").value(false));

        User afterDisable = userRepository.findByEmailIgnoreCase("mfa.trader@example.com").orElseThrow();
        assertThat(afterDisable.isTotpEnabled()).isFalse();
        assertThat(afterDisable.getTotpSecretEncrypted()).isNull();

        // Subsequent login succeeds directly without MFA challenge
        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "mfa.trader@example.com",
                    "password", password
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mfaRequired").value(false))
            .andExpect(jsonPath("$.accessToken").isNotEmpty());

        // Zero secrets leaked to logs
        String logs = capturedOutput.getAll();
        assertThat(logs).doesNotContain(password);
        assertThat(logs).doesNotContain(manualEntryKey);
        assertThat(logs).doesNotContain(setupToken);
        assertThat(logs).doesNotContain(mfaChallengeToken);
    }

    @Test
    void forgotAndResetPasswordSingleUseHashedAndZeroSecretLogs(CapturedOutput capturedOutput) throws Exception {
        String oldPassword = "OldPassword#2026!";
        String newPassword = "NewPassword#2027!";

        mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "reset.trader@example.com",
                    "password", oldPassword,
                    "fullName", "Reset Trader"
                ))))
            .andExpect(status().isCreated());

        // Unknown email returns 200 generic message with no dev preview token
        mockMvc.perform(post("/api/v1/auth/forgot-password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", "nobody@example.com"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.message").isNotEmpty())
            .andExpect(jsonPath("$.devResetToken").doesNotExist());

        // Registered user gets dev preview token in test profile (SMTP not configured)
        MvcResult forgotResult = mockMvc.perform(post("/api/v1/auth/forgot-password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", "reset.trader@example.com"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.devResetToken").isNotEmpty())
            .andExpect(jsonPath("$.devResetUrl").isNotEmpty())
            .andReturn();

        String rawResetToken = readJson(forgotResult).get("devResetToken").asText();
        String expectedHash = tokenHashUtil.sha256Hex(rawResetToken);

        List<PasswordResetToken> storedTokens = passwordResetTokenRepository.findAll();
        assertThat(storedTokens).hasSize(1);
        assertThat(storedTokens.get(0).getTokenHash()).isEqualTo(expectedHash);
        assertThat(storedTokens.get(0).getTokenHash()).isNotEqualTo(rawResetToken);

        // Weak new password rejected on /reset-password
        mockMvc.perform(post("/api/v1/auth/reset-password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "token", rawResetToken,
                    "newPassword", "weakpass"
                ))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        // Strong new password succeeds
        mockMvc.perform(post("/api/v1/auth/reset-password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "token", rawResetToken,
                    "newPassword", newPassword
                ))))
            .andExpect(status().isOk());

        // Old password fails; new password logs in
        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "reset.trader@example.com",
                    "password", oldPassword
                ))))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "reset.trader@example.com",
                    "password", newPassword
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accessToken").isNotEmpty());

        // Single-use token replay fails -> 400
        mockMvc.perform(post("/api/v1/auth/reset-password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "token", rawResetToken,
                    "newPassword", "AnotherPass#2028!"
                ))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_RESET_TOKEN"));

        String logs = capturedOutput.getAll();
        assertThat(logs).doesNotContain(rawResetToken);
        assertThat(logs).doesNotContain(oldPassword);
        assertThat(logs).doesNotContain(newPassword);
    }

    @Test
    void googleOAuthSignupAccountLinkingAndTwoFactorEnforcement() throws Exception {
        // 1. New user signup via Google creates GOOGLE account
        when(googleTokenVerifier.verifyIdToken("valid-google-new"))
            .thenReturn(new GoogleTokenVerifier.VerifiedGoogleUser(
                "google-sub-001", "fresh.gmail@gmail.com", "Fresh Gmail Trader", true
            ));

        mockMvc.perform(post("/api/v1/auth/google")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("idToken", "valid-google-new"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mfaRequired").value(false))
            .andExpect(jsonPath("$.accessToken").isNotEmpty())
            .andExpect(jsonPath("$.user.email").value("fresh.gmail@gmail.com"))
            .andExpect(jsonPath("$.user.authProvider").value("GOOGLE"));

        // Password login is rejected for GOOGLE-only account
        mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "fresh.gmail@gmail.com",
                    "password", "AnyStrongPass#2026!"
                ))))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("INVALID_CREDENTIALS"));

        // 2. Existing LOCAL user linking with Google upgrades to HYBRID
        String localPass = "HybridLocal#2026!";
        MvcResult regResult = mockMvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "email", "hybrid.trader@gmail.com",
                    "password", localPass,
                    "fullName", "Hybrid Trader"
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        String hybridJwt = readJson(regResult).get("accessToken").asText();

        when(googleTokenVerifier.verifyIdToken("valid-google-hybrid"))
            .thenReturn(new GoogleTokenVerifier.VerifiedGoogleUser(
                "google-sub-002", "hybrid.trader@gmail.com", "Hybrid Trader", true
            ));

        mockMvc.perform(post("/api/v1/auth/google")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("idToken", "valid-google-hybrid"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.user.authProvider").value("HYBRID"))
            .andExpect(jsonPath("$.accessToken").isNotEmpty());

        // 3. Enable 2FA on HYBRID user -> Google login also enforces 2FA challenge
        MvcResult setupRes = mockMvc.perform(post("/api/v1/auth/2fa/setup")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + hybridJwt))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode setupJson = readJson(setupRes);
        String secret = setupJson.get("manualEntryKey").asText();
        String setupToken = setupJson.get("setupToken").asText();

        mockMvc.perform(post("/api/v1/auth/2fa/enable")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + hybridJwt)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "setupToken", setupToken,
                    "code", totpUtil.generateCodeAt(secret, Instant.now())
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totpEnabled").value(true));

        MvcResult googleMfaResult = mockMvc.perform(post("/api/v1/auth/google")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("idToken", "valid-google-hybrid"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mfaRequired").value(true))
            .andExpect(jsonPath("$.mfaChallengeToken").isNotEmpty())
            .andExpect(jsonPath("$.accessToken").doesNotExist())
            .andReturn();

        String challengeToken = readJson(googleMfaResult).get("mfaChallengeToken").asText();
        mockMvc.perform(post("/api/v1/auth/login/2fa")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "mfaChallengeToken", challengeToken,
                    "code", totpUtil.generateCodeAt(secret, Instant.now())
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mfaRequired").value(false))
            .andExpect(jsonPath("$.accessToken").isNotEmpty());

        // 4. Invalid Google ID token returns 401
        when(googleTokenVerifier.verifyIdToken("tampered-token"))
            .thenThrow(new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_GOOGLE_TOKEN", "Invalid Google token"));

        mockMvc.perform(post("/api/v1/auth/google")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("idToken", "tampered-token"))))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("INVALID_GOOGLE_TOKEN"));
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
