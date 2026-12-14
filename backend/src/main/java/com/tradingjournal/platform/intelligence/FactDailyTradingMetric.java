package com.tradingjournal.platform.intelligence;

import com.tradingjournal.platform.account.TradingAccount;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(
    name = "fact_daily_trading_metrics",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_fact_daily_account_date",
            columnNames = {"trading_account_id", "trade_date_local"}
        )
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FactDailyTradingMetric {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 36, nullable = false, updatable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "trading_account_id", nullable = false)
    private TradingAccount tradingAccount;

    @Column(name = "trade_date_local", nullable = false)
    private LocalDate tradeDateLocal;

    @Column(name = "closed_trade_count", nullable = false)
    @Builder.Default
    private int closedTradeCount = 0;

    @Column(name = "winning_trades", nullable = false)
    @Builder.Default
    private int winningTrades = 0;

    @Column(name = "losing_trades", nullable = false)
    @Builder.Default
    private int losingTrades = 0;

    @Column(name = "breakeven_trades", nullable = false)
    @Builder.Default
    private int breakevenTrades = 0;

    @Column(name = "gross_profit", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal grossProfit = BigDecimal.ZERO;

    @Column(name = "gross_loss_abs", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal grossLossAbs = BigDecimal.ZERO;

    @Column(name = "net_pnl", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal netPnl = BigDecimal.ZERO;

    @Column(name = "commission_total", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal commissionTotal = BigDecimal.ZERO;

    @Column(name = "swap_total", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal swapTotal = BigDecimal.ZERO;

    @Column(name = "fee_total", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal feeTotal = BigDecimal.ZERO;

    @Column(name = "total_volume", precision = 12, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal totalVolume = BigDecimal.ZERO;

    @Column(name = "avg_holding_seconds", nullable = false)
    @Builder.Default
    private long avgHoldingSeconds = 0L;

    @Column(name = "avg_r_multiple", precision = 12, scale = 4)
    private BigDecimal avgRMultiple;

    @Column(name = "tagged_trade_count", nullable = false)
    @Builder.Default
    private int taggedTradeCount = 0;

    @Column(name = "revenge_trade_count", nullable = false)
    @Builder.Default
    private int revengeTradeCount = 0;

    @Column(name = "lot_spike_trade_count", nullable = false)
    @Builder.Default
    private int lotSpikeTradeCount = 0;

    @Column(name = "refreshed_at_utc", nullable = false)
    private Instant refreshedAtUtc;
}
