package com.tradingjournal.platform.auth;

public final class PasswordPolicy {

    /**
     * Strong password policy:
     * - 8 to 128 characters
     * - At least 1 uppercase letter (A-Z)
     * - At least 1 lowercase letter (a-z)
     * - At least 1 digit (0-9)
     * - At least 1 special character (non-alphanumeric, non-whitespace)
     * - No whitespace characters
     */
    public static final String REGEX = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9\\s])\\S{8,128}$";
    public static final String MESSAGE =
        "Password must be 8-128 characters with at least 1 uppercase letter, 1 lowercase letter, 1 number, 1 special character, and no spaces";

    private PasswordPolicy() {
    }
}
