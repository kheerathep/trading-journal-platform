package com.tradingjournal.platform.account;

import com.tradingjournal.platform.auth.User;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(
    name = "trading_accounts",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_trading_accounts_user_server_login",
            columnNames = {"user_id", "mt5_server", "mt5_login_hash"}
        )
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TradingAccount {

    public enum AccountType {
        PERSONAL, DEMO, PROP, OTHER
    }

    public enum SourceType {
        MT5_SYNC, MANUAL
    }

    public enum AccountMode {
        HEDGING, NETTING
    }

    public enum AccountStatus {
        ACTIVE, ARCHIVED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 36, nullable = false, updatable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "account_name", length = 100, nullable = false)
    private String accountName;

    @Column(name = "broker_name", length = 100)
    private String brokerName;

    @Column(name = "mt5_server", length = 100)
    private String mt5Server;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "mt5_login_hash", length = 64)
    private String mt5LoginHash;

    @Column(name = "mt5_login_masked", length = 32)
    private String mt5LoginMasked;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "account_type", length = 20, nullable = false)
    @Builder.Default
    private AccountType accountType = AccountType.PERSONAL;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "source_type", length = 20, nullable = false)
    @Builder.Default
    private SourceType sourceType = SourceType.MT5_SYNC;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "account_mode", length = 20)
    private AccountMode accountMode;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", length = 3, nullable = false)
    @Builder.Default
    private String currency = "USD";

    @Column(name = "timezone", length = 64, nullable = false)
    @Builder.Default
    private String timezone = "UTC";

    @Column(name = "initial_balance", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal initialBalance = BigDecimal.ZERO;

    @Column(name = "current_balance", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal currentBalance = BigDecimal.ZERO;

    @Column(name = "current_equity", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal currentEquity = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "account_status", length = 20, nullable = false)
    @Builder.Default
    private AccountStatus accountStatus = AccountStatus.ACTIVE;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
