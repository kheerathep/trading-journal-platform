-- ============================================================================
-- V1__init_schema.sql
-- Trading Journal Platform — Initial 8-Table Schema (MySQL 8, UTC, utf8mb4)
-- Conventions:
--   * All UTC timestamps: DATETIME(3)
--   * Money: DECIMAL(19,4)
--   * Prices: DECIMAL(19,8)
--   * Lot volumes: DECIMAL(12,4)
--   * UUID primary & foreign keys: CHAR(36)
-- ============================================================================

CREATE TABLE users (
    id            CHAR(36)     NOT NULL,
    email         VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    full_name     VARCHAR(120) NOT NULL,
    role          VARCHAR(20)  NOT NULL DEFAULT 'USER',
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at    DATETIME(3)  NOT NULL,
    updated_at    DATETIME(3)  NOT NULL,
    CONSTRAINT pk_users PRIMARY KEY (id),
    CONSTRAINT uk_users_email UNIQUE (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE trading_accounts (
    id               CHAR(36)       NOT NULL,
    user_id          CHAR(36)       NOT NULL,
    account_name     VARCHAR(100)   NOT NULL,
    broker_name      VARCHAR(100)   NULL,
    mt5_server       VARCHAR(100)   NULL,
    mt5_login_hash   CHAR(64)       NULL,
    mt5_login_masked VARCHAR(32)    NULL,
    account_type     VARCHAR(20)    NOT NULL DEFAULT 'PERSONAL',
    source_type      VARCHAR(20)    NOT NULL DEFAULT 'MT5_SYNC',
    account_mode     VARCHAR(20)    NULL,
    currency         CHAR(3)        NOT NULL DEFAULT 'USD',
    timezone         VARCHAR(64)    NOT NULL DEFAULT 'UTC',
    initial_balance  DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    current_balance  DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    current_equity   DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    account_status   VARCHAR(20)    NOT NULL DEFAULT 'ACTIVE',
    created_at       DATETIME(3)    NOT NULL,
    updated_at       DATETIME(3)    NOT NULL,
    CONSTRAINT pk_trading_accounts PRIMARY KEY (id),
    CONSTRAINT fk_trading_accounts_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT uk_trading_accounts_user_server_login UNIQUE (user_id, mt5_server, mt5_login_hash),
    INDEX idx_trading_accounts_user_status (user_id, account_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE mt5_integrations (
    id                          CHAR(36)        NOT NULL,
    trading_account_id          CHAR(36)        NOT NULL,
    token_hash                  CHAR(64)        NOT NULL,
    token_prefix                VARCHAR(8)      NOT NULL,
    connection_status           VARCHAR(20)     NOT NULL DEFAULT 'PENDING',
    initial_import_days         INT             NOT NULL DEFAULT 90,
    last_synced_deal_time_msc   BIGINT          NULL,
    last_synced_deal_ticket     BIGINT UNSIGNED NULL,
    last_heartbeat_at_utc       DATETIME(3)     NULL,
    last_successful_sync_at_utc DATETIME(3)     NULL,
    last_server_utc_offset_sec  INT             NULL,
    ea_version                  VARCHAR(32)     NULL,
    last_error_code             VARCHAR(64)     NULL,
    last_error_message          VARCHAR(500)    NULL,
    token_revoked_at_utc        DATETIME(3)     NULL,
    created_at                  DATETIME(3)     NOT NULL,
    updated_at                  DATETIME(3)     NOT NULL,
    CONSTRAINT pk_mt5_integrations PRIMARY KEY (id),
    CONSTRAINT fk_mt5_integrations_account FOREIGN KEY (trading_account_id) REFERENCES trading_accounts (id) ON DELETE RESTRICT,
    CONSTRAINT uk_mt5_integrations_account UNIQUE (trading_account_id),
    CONSTRAINT uk_mt5_integrations_token_hash UNIQUE (token_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE trades (
    id                  CHAR(36)        NOT NULL,
    trading_account_id  CHAR(36)        NOT NULL,
    mt5_position_id     BIGINT UNSIGNED NULL,
    leg_no              INT             NOT NULL DEFAULT 1,
    version             BIGINT          NOT NULL DEFAULT 0,
    source_type         VARCHAR(20)     NOT NULL DEFAULT 'MT5_SYNC',
    symbol              VARCHAR(32)     NOT NULL,
    direction           VARCHAR(10)     NOT NULL,
    status              VARCHAR(20)     NOT NULL,
    opened_at_utc       DATETIME(3)     NULL,
    closed_at_utc       DATETIME(3)     NULL,
    avg_entry_price     DECIMAL(19, 8)  NULL,
    avg_exit_price      DECIMAL(19, 8)  NULL,
    opened_volume       DECIMAL(12, 4)  NOT NULL DEFAULT 0.0000,
    closed_volume       DECIMAL(12, 4)  NOT NULL DEFAULT 0.0000,
    remaining_volume    DECIMAL(12, 4)  NOT NULL DEFAULT 0.0000,
    realized_gross_pnl  DECIMAL(19, 4)  NOT NULL DEFAULT 0.0000,
    commission_total    DECIMAL(19, 4)  NOT NULL DEFAULT 0.0000,
    swap_total          DECIMAL(19, 4)  NOT NULL DEFAULT 0.0000,
    fee_total           DECIMAL(19, 4)  NOT NULL DEFAULT 0.0000,
    realized_net_pnl    DECIMAL(19, 4)  NOT NULL DEFAULT 0.0000,
    initial_risk_amount DECIMAL(19, 4)  NULL,
    r_multiple          DECIMAL(12, 4)  NULL,
    strategy_tag        VARCHAR(100)    NULL,
    emotion_tag         VARCHAR(100)    NULL,
    mistake_tags        VARCHAR(500)    NULL,
    journal_notes       TEXT            NULL,
    rating              INT             NULL,
    created_at          DATETIME(3)     NOT NULL,
    updated_at          DATETIME(3)     NOT NULL,
    CONSTRAINT pk_trades PRIMARY KEY (id),
    CONSTRAINT fk_trades_account FOREIGN KEY (trading_account_id) REFERENCES trading_accounts (id) ON DELETE RESTRICT,
    CONSTRAINT uk_trades_account_position_leg UNIQUE (trading_account_id, mt5_position_id, leg_no),
    INDEX idx_trades_account_status_closed (trading_account_id, status, closed_at_utc),
    INDEX idx_trades_account_opened (trading_account_id, opened_at_utc)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE mt5_deals (
    id                     CHAR(36)        NOT NULL,
    trading_account_id     CHAR(36)        NOT NULL,
    integration_id         CHAR(36)        NOT NULL,
    external_deal_ticket   BIGINT UNSIGNED NOT NULL,
    external_order_ticket  BIGINT UNSIGNED NULL,
    external_position_id   BIGINT UNSIGNED NULL,
    symbol                 VARCHAR(32)     NULL,
    deal_type              VARCHAR(20)     NOT NULL,
    entry_type             VARCHAR(10)     NOT NULL,
    is_trading_deal        BOOLEAN         NOT NULL,
    volume                 DECIMAL(12, 4)  NOT NULL DEFAULT 0.0000,
    price                  DECIMAL(19, 8)  NOT NULL DEFAULT 0.00000000,
    profit                 DECIMAL(19, 4)  NOT NULL DEFAULT 0.0000,
    commission             DECIMAL(19, 4)  NOT NULL DEFAULT 0.0000,
    swap                   DECIMAL(19, 4)  NOT NULL DEFAULT 0.0000,
    fee                    DECIMAL(19, 4)  NOT NULL DEFAULT 0.0000,
    magic_number           BIGINT UNSIGNED NULL,
    reason                 VARCHAR(32)     NULL,
    comment                VARCHAR(255)    NULL,
    deal_time_msc          BIGINT          NOT NULL,
    server_utc_offset_sec  INT             NOT NULL,
    deal_time_utc          DATETIME(3)     NOT NULL,
    created_at             DATETIME(3)     NOT NULL,
    CONSTRAINT pk_mt5_deals PRIMARY KEY (id),
    CONSTRAINT fk_mt5_deals_account FOREIGN KEY (trading_account_id) REFERENCES trading_accounts (id) ON DELETE RESTRICT,
    CONSTRAINT fk_mt5_deals_integration FOREIGN KEY (integration_id) REFERENCES mt5_integrations (id) ON DELETE RESTRICT,
    CONSTRAINT uk_mt5_deals_account_ticket UNIQUE (trading_account_id, external_deal_ticket),
    INDEX idx_mt5_deals_account_position (trading_account_id, external_position_id),
    INDEX idx_mt5_deals_account_time (trading_account_id, deal_time_utc)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE trade_deal_allocations (
    id         CHAR(36)       NOT NULL,
    trade_id   CHAR(36)       NOT NULL,
    deal_id    CHAR(36)       NOT NULL,
    role       VARCHAR(10)    NOT NULL,
    volume     DECIMAL(12, 4) NOT NULL,
    profit     DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    commission DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    swap       DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    fee        DECIMAL(19, 4) NOT NULL DEFAULT 0.0000,
    created_at DATETIME(3)    NOT NULL,
    CONSTRAINT pk_trade_deal_allocations PRIMARY KEY (id),
    CONSTRAINT fk_allocations_trade FOREIGN KEY (trade_id) REFERENCES trades (id) ON DELETE CASCADE,
    CONSTRAINT fk_allocations_deal FOREIGN KEY (deal_id) REFERENCES mt5_deals (id) ON DELETE RESTRICT,
    CONSTRAINT uk_trade_deal_allocations UNIQUE (trade_id, deal_id, role),
    INDEX idx_allocations_deal (deal_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE risk_rules (
    id                 CHAR(36)       NOT NULL,
    trading_account_id CHAR(36)       NOT NULL,
    rule_type          VARCHAR(40)    NOT NULL,
    threshold_value    DECIMAL(19, 4) NOT NULL,
    warning_ratio      DECIMAL(5, 4)  NULL,
    is_active          BOOLEAN        NOT NULL DEFAULT TRUE,
    notify_channels    VARCHAR(120)   NULL,
    created_at         DATETIME(3)    NOT NULL,
    updated_at         DATETIME(3)    NOT NULL,
    CONSTRAINT pk_risk_rules PRIMARY KEY (id),
    CONSTRAINT fk_risk_rules_account FOREIGN KEY (trading_account_id) REFERENCES trading_accounts (id) ON DELETE RESTRICT,
    CONSTRAINT uk_risk_rules_account_type UNIQUE (trading_account_id, rule_type),
    INDEX idx_risk_rules_account_active (trading_account_id, is_active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE risk_alerts (
    id                   CHAR(36)       NOT NULL,
    trading_account_id   CHAR(36)       NOT NULL,
    risk_rule_id         CHAR(36)       NOT NULL,
    alert_type           VARCHAR(40)    NOT NULL,
    severity             VARCHAR(20)    NOT NULL,
    period_key           VARCHAR(64)    NOT NULL,
    observed_value       DECIMAL(19, 4) NOT NULL,
    threshold_value      DECIMAL(19, 4) NOT NULL,
    title                VARCHAR(200)   NOT NULL,
    details              TEXT           NOT NULL,
    ai_summary           TEXT           NULL,
    alert_status         VARCHAR(20)    NOT NULL DEFAULT 'OPEN',
    delivery_status      VARCHAR(20)    NOT NULL DEFAULT 'PENDING',
    delivery_attempts    INT            NOT NULL DEFAULT 0,
    last_delivery_error  VARCHAR(500)   NULL,
    triggered_at_utc     DATETIME(3)    NOT NULL,
    acknowledged_at_utc  DATETIME(3)    NULL,
    created_at           DATETIME(3)    NOT NULL,
    updated_at           DATETIME(3)    NOT NULL,
    CONSTRAINT pk_risk_alerts PRIMARY KEY (id),
    CONSTRAINT fk_risk_alerts_account FOREIGN KEY (trading_account_id) REFERENCES trading_accounts (id) ON DELETE RESTRICT,
    CONSTRAINT fk_risk_alerts_rule FOREIGN KEY (risk_rule_id) REFERENCES risk_rules (id) ON DELETE RESTRICT,
    CONSTRAINT uk_risk_alerts_rule_type_period UNIQUE (risk_rule_id, alert_type, period_key),
    INDEX idx_risk_alerts_account_triggered (trading_account_id, triggered_at_utc)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
