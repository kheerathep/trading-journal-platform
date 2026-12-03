package com.tradingjournal.platform.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.nio.charset.StandardCharsets;

@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "app.security")
public class AppSecurityProperties {

    @Valid
    private Jwt jwt = new Jwt();

    @NotBlank(message = "MT5_LOGIN_PEPPER must be configured")
    private String mt5LoginPepper;

    @AssertTrue(message = "MT5_LOGIN_PEPPER must be at least 16 bytes")
    public boolean isPepperLongEnough() {
        return mt5LoginPepper != null && mt5LoginPepper.getBytes(StandardCharsets.UTF_8).length >= 16;
    }

    @Getter
    @Setter
    public static class Jwt {

        @NotBlank(message = "JWT_SECRET must be configured")
        private String secret;

        @Positive(message = "JWT access expiration must be positive")
        private long accessExpirationMs = 7_200_000L;

        @AssertTrue(message = "JWT_SECRET must be at least 32 bytes")
        public boolean isSecretLongEnough() {
            return secret != null && secret.getBytes(StandardCharsets.UTF_8).length >= 32;
        }
    }
}
