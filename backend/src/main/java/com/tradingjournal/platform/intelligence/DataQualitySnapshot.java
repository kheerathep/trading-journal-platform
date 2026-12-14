package com.tradingjournal.platform.intelligence;

import com.tradingjournal.platform.account.TradingAccount;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "data_quality_snapshots")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DataQualitySnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 36, nullable = false, updatable = false)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "trading_account_id", nullable = false)
    private TradingAccount tradingAccount;

    @Column(name = "bronze_deal_count", nullable = false)
    @Builder.Default
    private int bronzeDealCount = 0;

    @Column(name = "silver_trade_count", nullable = false)
    @Builder.Default
    private int silverTradeCount = 0;

    @Column(name = "gold_daily_row_count", nullable = false)
    @Builder.Default
    private int goldDailyRowCount = 0;

    @Column(name = "unallocated_trading_deals", nullable = false)
    @Builder.Default
    private int unallocatedTradingDeals = 0;

    @Column(name = "incomplete_trade_count", nullable = false)
    @Builder.Default
    private int incompleteTradeCount = 0;

    @Column(name = "bronze_net_pnl", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal bronzeNetPnl = BigDecimal.ZERO;

    @Column(name = "silver_net_pnl", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal silverNetPnl = BigDecimal.ZERO;

    @Column(name = "reconciliation_diff", precision = 19, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal reconciliationDiff = BigDecimal.ZERO;

    @Column(name = "reconciliation_passed", nullable = false)
    @Builder.Default
    private boolean reconciliationPassed = true;

    @Column(name = "journal_completeness_pct", precision = 7, scale = 4, nullable = false)
    @Builder.Default
    private BigDecimal journalCompletenessPct = BigDecimal.ZERO;

    @Column(name = "ingestion_lag_seconds")
    private Long ingestionLagSeconds;

    @Column(name = "overall_quality_score", precision = 5, scale = 2, nullable = false)
    @Builder.Default
    private BigDecimal overallQualityScore = BigDecimal.ZERO;

    @Column(name = "evaluated_at_utc", nullable = false)
    private Instant evaluatedAtUtc;
}
