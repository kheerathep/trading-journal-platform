package com.tradingjournal.platform.auth.dto;

public record ForgotPasswordResponse(
    String message,
    String devResetToken,
    String devResetUrl
) {
}
