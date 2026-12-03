package com.tradingjournal.platform.auth;

import com.tradingjournal.platform.config.AppSecurityProperties;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class TotpAndPasswordPolicyTest {

    private final TotpUtil totpUtil = new TotpUtil();

    @Test
    void totpSecretGenerationVerificationClockSkewAndUri() {
        String secret = totpUtil.generateBase32Secret();
        assertThat(secret).matches("^[A-Z2-7]{32}$");

        Instant base = Instant.parse("2026-12-02T12:00:15Z");
        String codeAtBase = totpUtil.generateCodeAt(secret, base);
        assertThat(codeAtBase).matches("^[0-9]{6}$");

        // Valid within +/- 1 step (30s)
        assertThat(totpUtil.verifyCode(secret, codeAtBase, base)).isTrue();
        assertThat(totpUtil.verifyCode(secret, codeAtBase, base.plusSeconds(30))).isTrue();
        assertThat(totpUtil.verifyCode(secret, codeAtBase, base.minusSeconds(30))).isTrue();

        // Rejected outside +/- 1 step
        assertThat(totpUtil.verifyCode(secret, codeAtBase, base.plusSeconds(90))).isFalse();
        assertThat(totpUtil.verifyCode(secret, "abcdef", base)).isFalse();
        assertThat(totpUtil.verifyCode(secret, "12345", base)).isFalse();

        String uri = totpUtil.buildOtpAuthUri("Meridian Ledger", "trader@example.com", secret);
        assertThat(uri)
            .startsWith("otpauth://totp/Meridian%20Ledger%3Atrader%40example.com?")
            .contains("secret=" + secret)
            .contains("issuer=Meridian%20Ledger")
            .contains("digits=6")
            .contains("period=30");
    }

    @Test
    void totpSecretCipherUsesRandomizedIvAndRoundTrips() {
        AppSecurityProperties props = new AppSecurityProperties();
        props.getJwt().setSecret("unit-test-secret-key-at-least-32-bytes-long-2026");
        TotpSecretCipher cipher = new TotpSecretCipher(props);

        String secret = totpUtil.generateBase32Secret();
        String enc1 = cipher.encrypt(secret);
        String enc2 = cipher.encrypt(secret);

        assertThat(enc1).isNotEqualTo(secret);
        assertThat(enc1).isNotEqualTo(enc2);
        assertThat(cipher.decrypt(enc1)).isEqualTo(secret);
        assertThat(cipher.decrypt(enc2)).isEqualTo(secret);
    }

    @Test
    void passwordPolicyRegexMatchesStrongAndRejectsWeak() {
        Pattern pattern = Pattern.compile(PasswordPolicy.REGEX);

        assertThat(pattern.matcher("Aa1!bcde").matches()).isTrue();
        assertThat(pattern.matcher("SuperSecretPass!2026").matches()).isTrue();
        assertThat(pattern.matcher("DemoPass!2026").matches()).isTrue();

        assertThat(pattern.matcher("Aa1!bcd").matches()).isFalse();        // 7 chars
        assertThat(pattern.matcher("aa1!bcde").matches()).isFalse();       // missing upper
        assertThat(pattern.matcher("AA1!BCDE").matches()).isFalse();       // missing lower
        assertThat(pattern.matcher("Aa!!bcde").matches()).isFalse();       // missing digit
        assertThat(pattern.matcher("Aa12bcde").matches()).isFalse();       // missing special
        assertThat(pattern.matcher("Aa1! bcde").matches()).isFalse();      // space
    }
}
