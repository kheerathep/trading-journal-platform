package com.tradingjournal.platform.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record VerifyTwoFactorLoginRequest(
    @NotBlank(message = "MFA challenge token is required")
    String mfaChallengeToken,

    @NotBlank(message = "6-digit authentication code is required")
    @Pattern(regexp = "^[0-9]{6}$", message = "Authentication code must be 6 digits")
    String code
) {
}
