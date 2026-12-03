package com.tradingjournal.platform.auth;

public record AuthenticatedUserPrincipal(
    String userId,
    String email,
    User.Role role
) {
}
