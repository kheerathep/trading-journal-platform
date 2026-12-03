package com.tradingjournal.platform.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradingjournal.platform.common.exception.BusinessException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.LocatorAdapter;
import io.jsonwebtoken.ProtectedHeader;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.math.BigInteger;
import java.security.Key;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Cryptographically verifies Google OIDC RS256 ID Tokens against Google's official JWKS endpoint.
 * Strictly validates signature, issuer, audience (GOOGLE_CLIENT_ID), expiry, and email_verified.
 */
@Slf4j
@Service
public class GoogleJwksTokenVerifier implements GoogleTokenVerifier {

    private static final String GOOGLE_JWKS_URL = "https://www.googleapis.com/oauth2/v3/certs";
    private static final Set<String> VALID_ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");
    private static final Duration KEY_CACHE_TTL = Duration.ofMinutes(30);

    private final String googleClientId;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    private volatile Map<String, PublicKey> cachedKeys = Map.of();
    private volatile Instant keysExpiresAt = Instant.EPOCH;

    public GoogleJwksTokenVerifier(
        @Value("${app.security.google.client-id:}") String googleClientId,
        ObjectMapper objectMapper
    ) {
        this.googleClientId = googleClientId != null ? googleClientId.trim() : "";
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(5000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public boolean isConfigured() {
        return !googleClientId.isEmpty();
    }

    @Override
    public VerifiedGoogleUser verifyIdToken(String idToken) {
        if (!isConfigured()) {
            throw new BusinessException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "GOOGLE_AUTH_NOT_CONFIGURED",
                "Google sign-in is not configured on this server (set GOOGLE_CLIENT_ID)"
            );
        }
        if (idToken == null || idToken.isBlank()) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_GOOGLE_TOKEN", "Google ID token is required");
        }

        try {
            Jws<Claims> jws = parseWithKeyLocator(idToken.trim(), false);
            Claims claims = jws.getPayload();

            String issuer = claims.getIssuer();
            if (issuer == null || !VALID_ISSUERS.contains(issuer)) {
                throw new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_GOOGLE_TOKEN", "Invalid Google token issuer");
            }

            Set<String> audiences = claims.getAudience();
            if (audiences == null || !audiences.contains(googleClientId)) {
                throw new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_GOOGLE_TOKEN", "Google token audience mismatch");
            }

            String sub = claims.getSubject();
            String email = claims.get("email", String.class);
            Boolean emailVerified = claims.get("email_verified", Boolean.class);
            String name = claims.get("name", String.class);

            if (sub == null || sub.isBlank() || email == null || email.isBlank() || !Boolean.TRUE.equals(emailVerified)) {
                throw new BusinessException(
                    HttpStatus.UNAUTHORIZED,
                    "INVALID_GOOGLE_TOKEN",
                    "Google account must provide a verified email address"
                );
            }

            String resolvedName = (name != null && !name.isBlank())
                ? name.trim()
                : email.substring(0, email.indexOf('@'));
            if (resolvedName.length() > 120) {
                resolvedName = resolvedName.substring(0, 120);
            }

            return new VerifiedGoogleUser(sub.trim(), email.trim(), resolvedName, true);
        } catch (BusinessException ex) {
            throw ex;
        } catch (JwtException | IllegalArgumentException ex) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_GOOGLE_TOKEN", "Invalid or expired Google sign-in token");
        }
    }

    private Jws<Claims> parseWithKeyLocator(String idToken, boolean forceRefresh) {
        if (forceRefresh || Instant.now().isAfter(keysExpiresAt) || cachedKeys.isEmpty()) {
            refreshJwks();
        }
        try {
            return Jwts.parser()
                .clockSkewSeconds(60)
                .keyLocator(new LocatorAdapter<Key>() {
                    @Override
                    protected Key locate(ProtectedHeader header) {
                        String kid = header.getKeyId();
                        if (kid == null || kid.isBlank()) {
                            throw new JwtException("Missing kid header in Google ID token");
                        }
                        PublicKey key = cachedKeys.get(kid);
                        if (key == null) {
                            throw new KeyNotFoundException(kid);
                        }
                        return key;
                    }
                })
                .build()
                .parseSignedClaims(idToken);
        } catch (KeyNotFoundException ex) {
            if (!forceRefresh) {
                return parseWithKeyLocator(idToken, true);
            }
            throw new JwtException("Unknown Google signing key");
        }
    }

    private synchronized void refreshJwks() {
        try {
            String body = restClient.get()
                .uri(GOOGLE_JWKS_URL)
                .retrieve()
                .body(String.class);
            JsonNode root = objectMapper.readTree(body);
            JsonNode keysNode = root.path("keys");
            Map<String, PublicKey> parsed = new HashMap<>();
            KeyFactory rsaFactory = KeyFactory.getInstance("RSA");

            for (JsonNode keyNode : keysNode) {
                if (!"RSA".equals(keyNode.path("kty").asText())) {
                    continue;
                }
                String kid = keyNode.path("kid").asText(null);
                String nB64 = keyNode.path("n").asText(null);
                String eB64 = keyNode.path("e").asText(null);
                if (kid == null || nB64 == null || eB64 == null) {
                    continue;
                }
                BigInteger modulus = new BigInteger(1, Base64.getUrlDecoder().decode(nB64));
                BigInteger exponent = new BigInteger(1, Base64.getUrlDecoder().decode(eB64));
                PublicKey pubKey = rsaFactory.generatePublic(new RSAPublicKeySpec(modulus, exponent));
                parsed.put(kid, pubKey);
            }

            if (parsed.isEmpty()) {
                throw new IllegalStateException("Google JWKS returned no usable RSA keys");
            }
            this.cachedKeys = Map.copyOf(parsed);
            this.keysExpiresAt = Instant.now().plus(KEY_CACHE_TTL);
        } catch (Exception ex) {
            log.error("Failed to fetch Google OAuth JWKS public keys", ex);
            throw new BusinessException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "GOOGLE_JWKS_UNAVAILABLE",
                "Unable to verify Google sign-in right now; please try again"
            );
        }
    }

    private static final class KeyNotFoundException extends JwtException {
        KeyNotFoundException(String kid) {
            super("Key not found for kid=" + kid);
        }
    }
}
