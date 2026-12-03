package com.tradingjournal.platform.trade;

import com.tradingjournal.platform.mt5.Mt5Deal;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(
    name = "trade_deal_allocations",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_trade_deal_allocations",
            columnNames = {"trade_id", "deal_id", "role"}
        )
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TradeDealAllocation {

    public enum Role {
        ENTRY, EXIT
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 36, nullable = false, updatable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "trade_id", nullable = false)
    private Trade trade;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "deal_id", nullable = false)
    private Mt5Deal deal;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "role", length = 10, nullable = false)
    private Role role;

    @Column(name = "volume", precision = 12, scale = 4, nullable = false)
    private BigDecimal volume;

    @Column(name = "profit", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal profit = BigDecimal.ZERO;

    @Column(name = "commission", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal commission = BigDecimal.ZERO;

    @Column(name = "swap", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal swap = BigDecimal.ZERO;

    @Column(name = "fee", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal fee = BigDecimal.ZERO;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
