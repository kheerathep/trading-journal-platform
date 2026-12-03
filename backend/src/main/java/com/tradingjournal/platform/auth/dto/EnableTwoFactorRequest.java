package com.tradingjournal.platform.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record EnableTwoFactorRequest(
    @NotBlank(message = "2FA setup token is required")
    String setupToken,

    @NotBlank(message = "6-digit verification code is required")
    @Pattern(regexp = "^[0-9]{6}$", message = "Verification code must be 6 digits")
    String code
) {
}
