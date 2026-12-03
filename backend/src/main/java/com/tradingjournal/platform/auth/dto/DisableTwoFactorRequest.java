package com.tradingjournal.platform.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record DisableTwoFactorRequest(
    @NotBlank(message = "Current 6-digit authenticator code is required")
    @Pattern(regexp = "^[0-9]{6}$", message = "Authentication code must be 6 digits")
    String code
) {
}
