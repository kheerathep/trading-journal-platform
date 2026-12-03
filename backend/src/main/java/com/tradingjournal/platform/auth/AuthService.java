package com.tradingjournal.platform.auth;

import com.tradingjournal.platform.auth.dto.*;
import com.tradingjournal.platform.common.exception.BusinessException;
import com.tradingjournal.platform.common.util.TokenHashUtil;
import io.jsonwebtoken.Claims;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

@Service
public class AuthService {

    private static final String TOTP_ISSUER = "Meridian Ledger";
    private static final Duration PASSWORD_RESET_TTL = Duration.ofMinutes(15);
    private static final String GENERIC_RESET_MESSAGE =
        "If an account with that email exists, password reset instructions have been sent.";

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final LoginThrottleService loginThrottleService;
    private final TokenHashUtil tokenHashUtil;
    private final TotpUtil totpUtil;
    private final TotpSecretCipher totpSecretCipher;
    private final GoogleTokenVerifier googleTokenVerifier;
    private final PasswordResetEmailService passwordResetEmailService;
    private final String frontendBaseUrl;
    private final boolean devResetPreviewEnabled;

    private volatile String dummyPasswordHash;

    public AuthService(
        UserRepository userRepository,
        PasswordResetTokenRepository passwordResetTokenRepository,
        PasswordEncoder passwordEncoder,
        JwtTokenProvider jwtTokenProvider,
        LoginThrottleService loginThrottleService,
        TokenHashUtil tokenHashUtil,
        TotpUtil totpUtil,
        TotpSecretCipher totpSecretCipher,
        GoogleTokenVerifier googleTokenVerifier,
        PasswordResetEmailService passwordResetEmailService,
        @Value("${app.auth.frontend-base-url:http://localhost:5173}") String frontendBaseUrl,
        @Value("${app.auth.dev-reset-preview-enabled:false}") boolean devResetPreviewEnabled
    ) {
        this.userRepository = userRepository;
        this.passwordResetTokenRepository = passwordResetTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
        this.loginThrottleService = loginThrottleService;
        this.tokenHashUtil = tokenHashUtil;
        this.totpUtil = totpUtil;
        this.totpSecretCipher = totpSecretCipher;
        this.googleTokenVerifier = googleTokenVerifier;
        this.passwordResetEmailService = passwordResetEmailService;
        this.frontendBaseUrl = frontendBaseUrl != null
            ? frontendBaseUrl.trim().replaceAll("/+$", "")
            : "http://localhost:5173";
        this.devResetPreviewEnabled = devResetPreviewEnabled;
    }

    @PostConstruct
    void initDummyHash() {
        this.dummyPasswordHash = passwordEncoder.encode("timing-equalization-dummy-secret");
    }

    private String getOrInitDummyHash() {
        String current = this.dummyPasswordHash;
        if (current == null) {
            current = passwordEncoder.encode("timing-equalization-dummy-secret");
            this.dummyPasswordHash = current;
        }
        return current;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String normalizedEmail = normalizeEmail(request.email());

        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw BusinessException.conflict("EMAIL_ALREADY_REGISTERED", "Email is already registered");
        }

        User user = User.builder()
            .email(normalizedEmail)
            .passwordHash(passwordEncoder.encode(request.password()))
            .fullName(request.fullName().trim())
            .role(User.Role.USER)
            .status(User.Status.ACTIVE)
            .authProvider(User.AuthProvider.LOCAL)
            .totpEnabled(false)
            .build();

        User saved = userRepository.save(user);
        return issueAuthenticatedResponse(saved);
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request, String clientIp) {
        String normalizedEmail = normalizeEmail(request.email());
        String throttleKey = normalizedEmail + "|" + safeIp(clientIp);

        if (loginThrottleService.isBlocked(throttleKey)) {
            throw new BusinessException(
                HttpStatus.TOO_MANY_REQUESTS,
                "LOGIN_RATE_LIMITED",
                "Too many failed login attempts. Please try again later."
            );
        }

        User user = userRepository.findByEmailIgnoreCase(normalizedEmail).orElse(null);
        if (user == null || user.getAuthProvider() == User.AuthProvider.GOOGLE) {
            // Equalize BCrypt work to prevent email-existence and provider enumeration
            passwordEncoder.matches(request.password(), getOrInitDummyHash());
            loginThrottleService.recordFailure(throttleKey);
            throw new BusinessException(
                HttpStatus.UNAUTHORIZED,
                "INVALID_CREDENTIALS",
                "Invalid email or password"
            );
        }

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            loginThrottleService.recordFailure(throttleKey);
            throw new BusinessException(
                HttpStatus.UNAUTHORIZED,
                "INVALID_CREDENTIALS",
                "Invalid email or password"
            );
        }

        if (user.getStatus() != User.Status.ACTIVE) {
            throw new BusinessException(
                HttpStatus.UNAUTHORIZED,
                "USER_DISABLED",
                "User account is disabled"
            );
        }

        loginThrottleService.reset(throttleKey);

        if (user.isTotpEnabled()) {
            return AuthResponse.mfaChallenge(jwtTokenProvider.generateMfaChallengeToken(user));
        }

        return issueAuthenticatedResponse(user);
    }

    @Transactional(readOnly = true)
    public AuthResponse verifyTwoFactorLogin(VerifyTwoFactorLoginRequest request, String clientIp) {
        Claims claims = jwtTokenProvider.parseMfaChallengeToken(request.mfaChallengeToken())
            .orElseThrow(() -> new BusinessException(
                HttpStatus.UNAUTHORIZED,
                "INVALID_MFA_CHALLENGE",
                "Two-factor session expired or invalid; please sign in again"
            ));

        String userId = claims.getSubject();
        String throttleKey = "mfa|" + userId + "|" + safeIp(clientIp);
        if (loginThrottleService.isBlocked(throttleKey)) {
            throw new BusinessException(
                HttpStatus.TOO_MANY_REQUESTS,
                "MFA_RATE_LIMITED",
                "Too many invalid verification codes. Please try again later."
            );
        }

        User user = userRepository.findById(userId)
            .filter(u -> u.getStatus() == User.Status.ACTIVE)
            .orElseThrow(() -> new BusinessException(
                HttpStatus.UNAUTHORIZED,
                "UNAUTHORIZED",
                "User account not found or disabled"
            ));

        if (!user.isTotpEnabled() || user.getTotpSecretEncrypted() == null) {
            throw new BusinessException(
                HttpStatus.UNAUTHORIZED,
                "MFA_NOT_ENABLED",
                "Two-factor authentication is not enabled for this account"
            );
        }

        String secret = totpSecretCipher.decrypt(user.getTotpSecretEncrypted());
        if (!totpUtil.verifyCode(secret, request.code(), Instant.now())) {
            loginThrottleService.recordFailure(throttleKey);
            throw new BusinessException(
                HttpStatus.UNAUTHORIZED,
                "INVALID_TOTP_CODE",
                "Invalid 6-digit authentication code"
            );
        }

        loginThrottleService.reset(throttleKey);
        return issueAuthenticatedResponse(user);
    }

    @Transactional
    public AuthResponse authenticateWithGoogle(GoogleAuthRequest request, String clientIp) {
        GoogleTokenVerifier.VerifiedGoogleUser googleUser = googleTokenVerifier.verifyIdToken(request.idToken());
        String normalizedEmail = normalizeEmail(googleUser.email());

        User user = userRepository.findByGoogleSub(googleUser.googleSub()).orElse(null);
        if (user == null) {
            user = userRepository.findByEmailIgnoreCase(normalizedEmail).orElse(null);
            if (user != null) {
                if (user.getStatus() != User.Status.ACTIVE) {
                    throw new BusinessException(HttpStatus.UNAUTHORIZED, "USER_DISABLED", "User account is disabled");
                }
                if (user.getGoogleSub() != null && !user.getGoogleSub().equals(googleUser.googleSub())) {
                    throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "GOOGLE_ACCOUNT_CONFLICT",
                        "This email is already linked to a different Google identity"
                    );
                }
                user.setGoogleSub(googleUser.googleSub());
                if (user.getAuthProvider() == User.AuthProvider.LOCAL) {
                    user.setAuthProvider(User.AuthProvider.HYBRID);
                }
                user = userRepository.save(user);
            } else {
                // Create Google-authenticated user with an unguessable random password hash placeholder
                String unguessablePlaceholder = tokenHashUtil.generateRawIntegrationToken();
                User created = User.builder()
                    .email(normalizedEmail)
                    .passwordHash(passwordEncoder.encode(unguessablePlaceholder))
                    .fullName(googleUser.fullName())
                    .role(User.Role.USER)
                    .status(User.Status.ACTIVE)
                    .authProvider(User.AuthProvider.GOOGLE)
                    .googleSub(googleUser.googleSub())
                    .totpEnabled(false)
                    .build();
                user = userRepository.save(created);
            }
        } else if (user.getStatus() != User.Status.ACTIVE) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "USER_DISABLED", "User account is disabled");
        }

        if (user.isTotpEnabled()) {
            return AuthResponse.mfaChallenge(jwtTokenProvider.generateMfaChallengeToken(user));
        }

        return issueAuthenticatedResponse(user);
    }

    @Transactional(readOnly = true)
    public TwoFactorSetupResponse initiateTwoFactorSetup(String userId) {
        User user = requireActiveUser(userId);
        if (user.isTotpEnabled()) {
            throw BusinessException.conflict("MFA_ALREADY_ENABLED", "Two-factor authentication is already enabled");
        }

        String rawBase32Secret = totpUtil.generateBase32Secret();
        String encryptedSecret = totpSecretCipher.encrypt(rawBase32Secret);
        String setupToken = jwtTokenProvider.generateMfaSetupToken(user.getId(), encryptedSecret);
        String otpAuthUri = totpUtil.buildOtpAuthUri(TOTP_ISSUER, user.getEmail(), rawBase32Secret);

        return new TwoFactorSetupResponse(setupToken, rawBase32Secret, otpAuthUri, TOTP_ISSUER);
    }

    @Transactional
    public UserProfileResponse enableTwoFactor(String userId, EnableTwoFactorRequest request) {
        User user = requireActiveUser(userId);
        if (user.isTotpEnabled()) {
            throw BusinessException.conflict("MFA_ALREADY_ENABLED", "Two-factor authentication is already enabled");
        }

        Claims claims = jwtTokenProvider.parseMfaSetupToken(request.setupToken())
            .orElseThrow(() -> BusinessException.badRequest(
                "INVALID_MFA_SETUP_TOKEN",
                "2FA setup session expired or invalid; please generate a new QR code"
            ));

        if (!user.getId().equals(claims.getSubject())) {
            throw BusinessException.badRequest("INVALID_MFA_SETUP_TOKEN", "2FA setup token does not match current user");
        }

        String encryptedSecret = claims.get("sec", String.class);
        if (encryptedSecret == null || encryptedSecret.isBlank()) {
            throw BusinessException.badRequest("INVALID_MFA_SETUP_TOKEN", "Invalid 2FA setup token payload");
        }

        String base32Secret = totpSecretCipher.decrypt(encryptedSecret);
        if (!totpUtil.verifyCode(base32Secret, request.code(), Instant.now())) {
            throw BusinessException.badRequest(
                "INVALID_TOTP_CODE",
                "Invalid 6-digit verification code; check your authenticator clock and try again"
            );
        }

        user.setTotpEnabled(true);
        user.setTotpSecretEncrypted(encryptedSecret);
        user.setTotpEnabledAtUtc(Instant.now());
        User saved = userRepository.save(user);
        return UserProfileResponse.from(saved);
    }

    @Transactional
    public UserProfileResponse disableTwoFactor(String userId, DisableTwoFactorRequest request) {
        User user = requireActiveUser(userId);
        if (!user.isTotpEnabled() || user.getTotpSecretEncrypted() == null) {
            throw BusinessException.badRequest("MFA_NOT_ENABLED", "Two-factor authentication is not currently enabled");
        }

        String base32Secret = totpSecretCipher.decrypt(user.getTotpSecretEncrypted());
        if (!totpUtil.verifyCode(base32Secret, request.code(), Instant.now())) {
            throw BusinessException.badRequest("INVALID_TOTP_CODE", "Invalid 6-digit authentication code");
        }

        user.setTotpEnabled(false);
        user.setTotpSecretEncrypted(null);
        user.setTotpEnabledAtUtc(null);
        User saved = userRepository.save(user);
        return UserProfileResponse.from(saved);
    }

    @Transactional
    public ForgotPasswordResponse forgotPassword(ForgotPasswordRequest request, String clientIp) {
        String normalizedEmail = normalizeEmail(request.email());
        String throttleKey = "reset|" + normalizedEmail + "|" + safeIp(clientIp);
        if (loginThrottleService.isBlocked(throttleKey)) {
            throw new BusinessException(
                HttpStatus.TOO_MANY_REQUESTS,
                "RESET_RATE_LIMITED",
                "Too many password reset requests. Please try again later."
            );
        }
        loginThrottleService.recordFailure(throttleKey);

        User user = userRepository.findByEmailIgnoreCase(normalizedEmail)
            .filter(u -> u.getStatus() == User.Status.ACTIVE)
            .orElse(null);

        if (user == null) {
            return new ForgotPasswordResponse(GENERIC_RESET_MESSAGE, null, null);
        }

        Instant now = Instant.now();
        passwordResetTokenRepository.invalidateActiveTokensForUser(user.getId(), now);

        String rawToken = tokenHashUtil.generateRawIntegrationToken();
        String tokenHash = tokenHashUtil.sha256Hex(rawToken);
        PasswordResetToken resetToken = PasswordResetToken.builder()
            .user(user)
            .tokenHash(tokenHash)
            .expiresAtUtc(now.plus(PASSWORD_RESET_TTL))
            .build();
        passwordResetTokenRepository.save(resetToken);

        String resetUrl = frontendBaseUrl + "/reset-password?token="
            + URLEncoder.encode(rawToken, StandardCharsets.UTF_8);

        boolean sentViaSmtp = passwordResetEmailService.sendResetEmail(user.getEmail(), user.getFullName(), resetUrl);
        if (!sentViaSmtp && devResetPreviewEnabled) {
            return new ForgotPasswordResponse(GENERIC_RESET_MESSAGE, rawToken, resetUrl);
        }

        return new ForgotPasswordResponse(GENERIC_RESET_MESSAGE, null, null);
    }

    @Transactional
    public void resetPassword(ResetPasswordRequest request) {
        String tokenHash = tokenHashUtil.sha256Hex(request.token().trim());
        PasswordResetToken resetToken = passwordResetTokenRepository.findByTokenHashWithUser(tokenHash)
            .orElseThrow(() -> BusinessException.badRequest(
                "INVALID_RESET_TOKEN",
                "Password reset link is invalid or has expired"
            ));

        Instant now = Instant.now();
        if (resetToken.getUsedAtUtc() != null || !resetToken.getExpiresAtUtc().isAfter(now)) {
            throw BusinessException.badRequest(
                "INVALID_RESET_TOKEN",
                "Password reset link is invalid or has expired"
            );
        }

        User user = resetToken.getUser();
        if (user.getStatus() != User.Status.ACTIVE) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "USER_DISABLED", "User account is disabled");
        }

        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        if (user.getAuthProvider() == User.AuthProvider.GOOGLE) {
            user.setAuthProvider(User.AuthProvider.HYBRID);
        }
        userRepository.save(user);

        resetToken.setUsedAtUtc(now);
        passwordResetTokenRepository.save(resetToken);
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getProfile(String userId) {
        return UserProfileResponse.from(requireActiveUser(userId));
    }

    private User requireActiveUser(String userId) {
        return userRepository.findById(userId)
            .filter(u -> u.getStatus() == User.Status.ACTIVE)
            .orElseThrow(() -> new BusinessException(
                HttpStatus.UNAUTHORIZED,
                "UNAUTHORIZED",
                "Authenticated user not found or disabled"
            ));
    }

    private AuthResponse issueAuthenticatedResponse(User user) {
        String accessToken = jwtTokenProvider.generateAccessToken(user);
        return AuthResponse.authenticated(
            accessToken,
            Math.toIntExact(jwtTokenProvider.getAccessExpirationSeconds()),
            UserProfileResponse.from(user)
        );
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String safeIp(String clientIp) {
        return clientIp != null && !clientIp.isBlank() ? clientIp.trim() : "unknown";
    }
}
