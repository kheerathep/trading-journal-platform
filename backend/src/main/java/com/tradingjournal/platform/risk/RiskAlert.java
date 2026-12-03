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
    name = "risk_alerts",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_risk_alerts_rule_type_period",
            columnNames = {"risk_rule_id", "alert_type", "period_key"}
        )
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RiskAlert {

    public enum Severity {
        WARNING, CRITICAL
    }

    public enum AlertStatus {
        OPEN, ACKNOWLEDGED
    }

    public enum DeliveryStatus {
        PENDING, SENT, FAILED, SKIPPED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 36, nullable = false, updatable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "trading_account_id", nullable = false)
    private TradingAccount tradingAccount;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "risk_rule_id", nullable = false)
    private RiskRule riskRule;

    @Column(name = "alert_type", length = 40, nullable = false)
    private String alertType;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "severity", length = 20, nullable = false)
    private Severity severity;

    @Column(name = "period_key", length = 64, nullable = false)
    private String periodKey;

    @Column(name = "observed_value", precision = 19, scale = 4, nullable = false)
    private BigDecimal observedValue;

    @Column(name = "threshold_value", precision = 19, scale = 4, nullable = false)
    private BigDecimal thresholdValue;

    @Column(name = "title", length = 200, nullable = false)
    private String title;

    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "details", columnDefinition = "TEXT", nullable = false)
    private String details;

    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "ai_summary", columnDefinition = "TEXT")
    private String aiSummary;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "alert_status", length = 20, nullable = false)
    @Builder.Default
    private AlertStatus alertStatus = AlertStatus.OPEN;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "delivery_status", length = 20, nullable = false)
    @Builder.Default
    private DeliveryStatus deliveryStatus = DeliveryStatus.PENDING;

    @Column(name = "delivery_attempts", nullable = false)
    @Builder.Default
    private int deliveryAttempts = 0;

    @Column(name = "last_delivery_error", length = 500)
    private String lastDeliveryError;

    @Column(name = "triggered_at_utc", nullable = false)
    private Instant triggeredAtUtc;

    @Column(name = "acknowledged_at_utc")
    private Instant acknowledgedAtUtc;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
