package com.tradingjournal.platform.auth;

public interface GoogleTokenVerifier {

    VerifiedGoogleUser verifyIdToken(String idToken);

    boolean isConfigured();

    record VerifiedGoogleUser(
        String googleSub,
        String email,
        String fullName,
        boolean emailVerified
    ) {
    }
}
