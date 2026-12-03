package com.tradingjournal.platform.auth;

import com.tradingjournal.platform.config.AppSecurityProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

@Component
public class JwtTokenProvider {

    private static final String CLAIM_TOKEN_USE = "token_use";
    private static final String USE_ACCESS = "ACCESS";
    private static final String USE_MFA_CHALLENGE = "MFA_CHALLENGE";
    private static final String USE_MFA_SETUP = "MFA_SETUP";
    private static final Duration MFA_CHALLENGE_TTL = Duration.ofMinutes(5);
    private static final Duration MFA_SETUP_TTL = Duration.ofMinutes(10);

    private final SecretKey signingKey;
    private final long accessExpirationMs;

    public JwtTokenProvider(AppSecurityProperties securityProperties) {
        byte[] keyBytes = securityProperties.getJwt().getSecret().getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < 32) {
            throw new IllegalArgumentException("JWT secret must be at least 32 bytes for HS256");
        }
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        this.accessExpirationMs = securityProperties.getJwt().getAccessExpirationMs();
    }

    public String generateAccessToken(User user) {
        Instant now = Instant.now();
        Instant expiry = now.plusMillis(accessExpirationMs);

        return Jwts.builder()
            .subject(user.getId())
            .claim(CLAIM_TOKEN_USE, USE_ACCESS)
            .claim("email", user.getEmail())
            .claim("role", user.getRole().name())
            .issuedAt(Date.from(now))
            .expiration(Date.from(expiry))
            .signWith(signingKey, Jwts.SIG.HS256)
            .compact();
    }

    public String generateMfaChallengeToken(User user) {
        Instant now = Instant.now();
        Instant expiry = now.plus(MFA_CHALLENGE_TTL);

        return Jwts.builder()
            .subject(user.getId())
            .claim(CLAIM_TOKEN_USE, USE_MFA_CHALLENGE)
            .issuedAt(Date.from(now))
            .expiration(Date.from(expiry))
            .signWith(signingKey, Jwts.SIG.HS256)
            .compact();
    }

    public String generateMfaSetupToken(String userId, String encryptedSecret) {
        Instant now = Instant.now();
        Instant expiry = now.plus(MFA_SETUP_TTL);

        return Jwts.builder()
            .subject(userId)
            .claim(CLAIM_TOKEN_USE, USE_MFA_SETUP)
            .claim("sec", encryptedSecret)
            .issuedAt(Date.from(now))
            .expiration(Date.from(expiry))
            .signWith(signingKey, Jwts.SIG.HS256)
            .compact();
    }

    /**
     * Validates standard Bearer ACCESS tokens only. Explicitly rejects MFA_CHALLENGE and MFA_SETUP tokens.
     */
    public Optional<Claims> parseAndValidate(String token) {
        return parseWithExpectedUse(token, USE_ACCESS);
    }

    public Optional<Claims> parseMfaChallengeToken(String token) {
        return parseWithExpectedUse(token, USE_MFA_CHALLENGE);
    }

    public Optional<Claims> parseMfaSetupToken(String token) {
        return parseWithExpectedUse(token, USE_MFA_SETUP);
    }

    public long getAccessExpirationSeconds() {
        return accessExpirationMs / 1000L;
    }

    private Optional<Claims> parseWithExpectedUse(String token, String expectedUse) {
        try {
            Claims claims = Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
            String tokenUse = claims.get(CLAIM_TOKEN_USE, String.class);
            if (!expectedUse.equals(tokenUse)) {
                return Optional.empty();
            }
            return Optional.of(claims);
        } catch (JwtException | IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}
