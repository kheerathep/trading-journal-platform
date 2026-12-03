package com.tradingjournal.platform.auth.dto;

import com.tradingjournal.platform.auth.User;

import java.time.Instant;

public record UserProfileResponse(
    String id,
    String email,
    String fullName,
    User.Role role,
    User.Status status,
    User.AuthProvider authProvider,
    boolean totpEnabled,
    Instant createdAt
) {
    public static UserProfileResponse from(User user) {
        return new UserProfileResponse(
            user.getId(),
            user.getEmail(),
            user.getFullName(),
            user.getRole(),
            user.getStatus(),
            user.getAuthProvider(),
            user.isTotpEnabled(),
            user.getCreatedAt()
        );
    }
}
