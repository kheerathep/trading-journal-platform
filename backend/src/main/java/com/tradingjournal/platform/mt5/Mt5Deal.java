package com.tradingjournal.platform.mt5;

import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.common.persistence.UnsignedBigIntJdbcType;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcType;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;

@Entity
@Immutable
@Table(
    name = "mt5_deals",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_mt5_deals_account_ticket",
            columnNames = {"trading_account_id", "external_deal_ticket"}
        )
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Mt5Deal {

    public enum DealType {
        BUY, SELL, BALANCE, CREDIT, CHARGE, CORRECTION, BONUS, COMMISSION, OTHER
    }

    public enum EntryType {
        IN, OUT, INOUT, OUT_BY, NONE
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 36, nullable = false, updatable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "trading_account_id", nullable = false, updatable = false)
    private TradingAccount tradingAccount;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "integration_id", nullable = false, updatable = false)
    private Mt5Integration integration;

    @JdbcType(UnsignedBigIntJdbcType.class)
    @Column(name = "external_deal_ticket", columnDefinition = "BIGINT UNSIGNED", nullable = false, updatable = false)
    private BigInteger externalDealTicket;

    @JdbcType(UnsignedBigIntJdbcType.class)
    @Column(name = "external_order_ticket", columnDefinition = "BIGINT UNSIGNED", updatable = false)
    private BigInteger externalOrderTicket;

    @JdbcType(UnsignedBigIntJdbcType.class)
    @Column(name = "external_position_id", columnDefinition = "BIGINT UNSIGNED", updatable = false)
    private BigInteger externalPositionId;

    @Column(name = "symbol", length = 32, updatable = false)
    private String symbol;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "deal_type", length = 20, nullable = false, updatable = false)
    private DealType dealType;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "entry_type", length = 10, nullable = false, updatable = false)
    private EntryType entryType;

    @Column(name = "is_trading_deal", nullable = false, updatable = false)
    private boolean tradingDeal;

    @Column(name = "volume", precision = 12, scale = 4, nullable = false, updatable = false)
    @Builder.Default
    private BigDecimal volume = BigDecimal.ZERO;

    @Column(name = "price", precision = 19, scale = 8, nullable = false, updatable = false)
    @Builder.Default
    private BigDecimal price = BigDecimal.ZERO;

    @Column(name = "profit", precision = 19, scale = 4, nullable = false, updatable = false)
    @Builder.Default
    private BigDecimal profit = BigDecimal.ZERO;

    @Column(name = "commission", precision = 19, scale = 4, nullable = false, updatable = false)
    @Builder.Default
    private BigDecimal commission = BigDecimal.ZERO;

    @Column(name = "swap", precision = 19, scale = 4, nullable = false, updatable = false)
    @Builder.Default
    private BigDecimal swap = BigDecimal.ZERO;

    @Column(name = "fee", precision = 19, scale = 4, nullable = false, updatable = false)
    @Builder.Default
    private BigDecimal fee = BigDecimal.ZERO;

    @JdbcType(UnsignedBigIntJdbcType.class)
    @Column(name = "magic_number", columnDefinition = "BIGINT UNSIGNED", updatable = false)
    private BigInteger magicNumber;

    @Column(name = "reason", length = 32, updatable = false)
    private String reason;

    @Column(name = "comment", length = 255, updatable = false)
    private String comment;

    @Column(name = "deal_time_msc", nullable = false, updatable = false)
    private Long dealTimeMsc;

    @Column(name = "server_utc_offset_sec", nullable = false, updatable = false)
    private Integer serverUtcOffsetSec;

    @Column(name = "deal_time_utc", nullable = false, updatable = false)
    private Instant dealTimeUtc;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
