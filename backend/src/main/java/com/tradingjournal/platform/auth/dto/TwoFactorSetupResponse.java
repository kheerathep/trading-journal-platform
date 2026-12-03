package com.tradingjournal.platform.auth.dto;

public record TwoFactorSetupResponse(
    String setupToken,
    String manualEntryKey,
    String otpAuthUri,
    String issuer
) {
}
