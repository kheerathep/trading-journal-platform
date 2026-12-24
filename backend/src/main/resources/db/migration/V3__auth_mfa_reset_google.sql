-- ============================================================================
-- V3__auth_mfa_reset_google.sql
-- Adds TOTP 2FA fields, Google OAuth identity binding, and password reset tokens
-- All timestamps strictly DATETIME(3) UTC, UUIDs CHAR(36).
-- ============================================================================

-- Separate ALTER TABLE statements for compatibility with both MySQL 8 and TiDB
ALTER TABLE users ADD COLUMN auth_provider         VARCHAR(20)  NOT NULL DEFAULT 'LOCAL' AFTER status;
ALTER TABLE users ADD COLUMN google_sub            VARCHAR(255) NULL AFTER auth_provider;
ALTER TABLE users ADD COLUMN totp_enabled          BOOLEAN      NOT NULL DEFAULT FALSE AFTER google_sub;
ALTER TABLE users ADD COLUMN totp_secret_encrypted VARCHAR(255) NULL AFTER totp_enabled;
ALTER TABLE users ADD COLUMN totp_enabled_at_utc   DATETIME(3)  NULL AFTER totp_secret_encrypted;
ALTER TABLE users ADD CONSTRAINT uk_users_google_sub UNIQUE (google_sub);

CREATE TABLE password_reset_tokens (
    id             CHAR(36)    NOT NULL,
    user_id        CHAR(36)    NOT NULL,
    token_hash     CHAR(64)    NOT NULL,
    expires_at_utc DATETIME(3) NOT NULL,
    used_at_utc    DATETIME(3) NULL,
    created_at     DATETIME(3) NOT NULL,
    CONSTRAINT pk_password_reset_tokens PRIMARY KEY (id),
    CONSTRAINT fk_password_reset_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT uk_password_reset_token_hash UNIQUE (token_hash),
    INDEX idx_password_reset_user_created (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
