package com.tradingjournal.platform.risk;

import com.tradingjournal.platform.account.TradingAccount;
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
    name = "risk_rules",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_risk_rules_account_type",
            columnNames = {"trading_account_id", "rule_type"}
        )
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RiskRule {

    public enum RuleType {
        MAX_DAILY_LOSS_AMT,
        MAX_DAILY_LOSS_PCT,
        MAX_CONSECUTIVE_LOSSES,
        MAX_DRAWDOWN_PCT,
        MAX_POSITION_LOT
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 36, nullable = false, updatable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "trading_account_id", nullable = false)
    private TradingAccount tradingAccount;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "rule_type", length = 40, nullable = false)
    private RuleType ruleType;

    @Column(name = "threshold_value", precision = 19, scale = 4, nullable = false)
    private BigDecimal thresholdValue;

    @Column(name = "warning_ratio", precision = 5, scale = 4)
    private BigDecimal warningRatio;

    @Column(name = "is_active", nullable = false)
    @Builder.Default
    private boolean active = true;

    @Column(name = "notify_channels", length = 120)
    private String notifyChannels;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
