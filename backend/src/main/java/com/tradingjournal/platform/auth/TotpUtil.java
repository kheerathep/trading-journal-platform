package com.tradingjournal.platform.auth;

import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Locale;

/**
 * Pure RFC 6238 / RFC 4648 TOTP (HMAC-SHA1, 6 digits, 30-second window) utility
 * with constant-time code verification and +/-1 window clock-skew tolerance.
 */
@Component
public class TotpUtil {

    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final int SECRET_BYTES = 20; // 160-bit secret
    private static final long PERIOD_SECONDS = 30L;
    private static final int CODE_DIGITS = 6;
    private static final int MODULUS = 1_000_000;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    public String generateBase32Secret() {
        byte[] raw = new byte[SECRET_BYTES];
        SECURE_RANDOM.nextBytes(raw);
        return encodeBase32(raw);
    }

    public boolean verifyCode(String base32Secret, String candidateCode, Instant now) {
        if (base32Secret == null || base32Secret.isBlank() || candidateCode == null) {
            return false;
        }
        String normalizedCode = candidateCode.replaceAll("\\s+", "");
        if (!normalizedCode.matches("^[0-9]{6}$")) {
            return false;
        }

        byte[] key = decodeBase32(base32Secret);
        if (key.length == 0) {
            return false;
        }

        long currentCounter = Math.floorDiv(now.getEpochSecond(), PERIOD_SECONDS);
        byte[] candidateBytes = normalizedCode.getBytes(StandardCharsets.UTF_8);

        for (long offset = -1L; offset <= 1L; offset++) {
            String expected = generateCodeForCounter(key, currentCounter + offset);
            if (MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), candidateBytes)) {
                return true;
            }
        }
        return false;
    }

    public String generateCodeAt(String base32Secret, Instant instant) {
        byte[] key = decodeBase32(base32Secret);
        long counter = Math.floorDiv(instant.getEpochSecond(), PERIOD_SECONDS);
        return generateCodeForCounter(key, counter);
    }

    public String buildOtpAuthUri(String issuer, String accountEmail, String base32Secret) {
        String encodedIssuer = urlEncode(issuer);
        String encodedLabel = urlEncode(issuer + ":" + accountEmail);
        return "otpauth://totp/" + encodedLabel
            + "?secret=" + base32Secret
            + "&issuer=" + encodedIssuer
            + "&algorithm=SHA1&digits=" + CODE_DIGITS
            + "&period=" + PERIOD_SECONDS;
    }

    private String generateCodeForCounter(byte[] key, long counter) {
        try {
            byte[] data = ByteBuffer.allocate(8).putLong(counter).array();
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] hash = mac.doFinal(data);

            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                | ((hash[offset + 1] & 0xFF) << 16)
                | ((hash[offset + 2] & 0xFF) << 8)
                | (hash[offset + 3] & 0xFF);

            int otp = binary % MODULUS;
            return String.format(Locale.ROOT, "%06d", otp);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute TOTP code", ex);
        }
    }

    private String encodeBase32(byte[] data) {
        StringBuilder out = new StringBuilder((data.length * 8 + 4) / 5);
        int buffer = 0;
        int bitsLeft = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                int index = (buffer >> (bitsLeft - 5)) & 0x1F;
                out.append(BASE32_ALPHABET.charAt(index));
                bitsLeft -= 5;
            }
        }
        if (bitsLeft > 0) {
            int index = (buffer << (5 - bitsLeft)) & 0x1F;
            out.append(BASE32_ALPHABET.charAt(index));
        }
        return out.toString();
    }

    private byte[] decodeBase32(String base32) {
        String cleaned = base32.trim().replace("=", "").replace(" ", "").toUpperCase(Locale.ROOT);
        if (cleaned.isEmpty()) {
            return new byte[0];
        }
        byte[] out = new byte[(cleaned.length() * 5) / 8];
        int buffer = 0;
        int bitsLeft = 0;
        int outIdx = 0;
        for (int i = 0; i < cleaned.length(); i++) {
            int val = BASE32_ALPHABET.indexOf(cleaned.charAt(i));
            if (val < 0) {
                return new byte[0];
            }
            buffer = (buffer << 5) | val;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                out[outIdx++] = (byte) ((buffer >> (bitsLeft - 8)) & 0xFF);
                bitsLeft -= 8;
            }
        }
        return out;
    }

    private String urlEncode(String raw) {
        return URLEncoder.encode(raw, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
