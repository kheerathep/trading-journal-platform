package com.tradingjournal.platform.trade;

import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.common.persistence.UnsignedBigIntJdbcType;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcType;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;

@Entity
@Table(
    name = "trades",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_trades_account_position_leg",
            columnNames = {"trading_account_id", "mt5_position_id", "leg_no"}
        )
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Trade {

    public enum SourceType {
        MT5_SYNC, MANUAL
    }

    public enum Direction {
        LONG, SHORT
    }

    public enum Status {
        OPEN, PARTIALLY_CLOSED, CLOSED, INCOMPLETE
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 36, nullable = false, updatable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "trading_account_id", nullable = false)
    private TradingAccount tradingAccount;

    @JdbcType(UnsignedBigIntJdbcType.class)
    @Column(name = "mt5_position_id", columnDefinition = "BIGINT UNSIGNED")
    private BigInteger mt5PositionId;

    @Column(name = "leg_no", nullable = false)
    @Builder.Default
    private int legNo = 1;

    @Version
    @Column(name = "version", nullable = false)
    @Builder.Default
    private Long version = 0L;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "source_type", length = 20, nullable = false)
    @Builder.Default
    private SourceType sourceType = SourceType.MT5_SYNC;

    @Column(name = "symbol", length = 32, nullable = false)
    private String symbol;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "direction", length = 10, nullable = false)
    private Direction direction;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", length = 20, nullable = false)
    private Status status;

    @Column(name = "opened_at_utc")
    private Instant openedAtUtc;

    @Column(name = "closed_at_utc")
    private Instant closedAtUtc;

    @Column(name = "avg_entry_price", precision = 19, scale = 8)
    private BigDecimal avgEntryPrice;

    @Column(name = "avg_exit_price", precision = 19, scale = 8)
    private BigDecimal avgExitPrice;

    @Column(name = "opened_volume", precision = 12, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal openedVolume = BigDecimal.ZERO;

    @Column(name = "closed_volume", precision = 12, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal closedVolume = BigDecimal.ZERO;

    @Column(name = "remaining_volume", precision = 12, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal remainingVolume = BigDecimal.ZERO;

    @Column(name = "realized_gross_pnl", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal realizedGrossPnl = BigDecimal.ZERO;

    @Column(name = "commission_total", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal commissionTotal = BigDecimal.ZERO;

    @Column(name = "swap_total", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal swapTotal = BigDecimal.ZERO;

    @Column(name = "fee_total", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal feeTotal = BigDecimal.ZERO;

    @Column(name = "realized_net_pnl", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal realizedNetPnl = BigDecimal.ZERO;

    @Column(name = "initial_risk_amount", precision = 19, scale = 4)
    private BigDecimal initialRiskAmount;

    @Column(name = "r_multiple", precision = 12, scale = 4)
    private BigDecimal rMultiple;

    @Column(name = "strategy_tag", length = 100)
    private String strategyTag;

    @Column(name = "emotion_tag", length = 100)
    private String emotionTag;

    @Column(name = "mistake_tags", length = 500)
    private String mistakeTags;

    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "journal_notes", columnDefinition = "TEXT")
    private String journalNotes;

    @Column(name = "rating")
    private Integer rating;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
