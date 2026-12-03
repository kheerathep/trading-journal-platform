package com.tradingjournal.platform.auth.dto;

public record AuthResponse(
    String accessToken,
    String tokenType,
    Integer expiresInSeconds,
    UserProfileResponse user,
    boolean mfaRequired,
    String mfaChallengeToken
) {
    public static AuthResponse authenticated(String accessToken, int expiresInSeconds, UserProfileResponse user) {
        return new AuthResponse(accessToken, "Bearer", expiresInSeconds, user, false, null);
    }

    public static AuthResponse mfaChallenge(String mfaChallengeToken) {
        return new AuthResponse(null, null, null, null, true, mfaChallengeToken);
    }
}
