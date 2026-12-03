package com.tradingjournal.platform.mt5;

import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.common.persistence.UnsignedBigIntJdbcType;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcType;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.math.BigInteger;
import java.time.Instant;

@Entity
@Table(
    name = "mt5_integrations",
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_mt5_integrations_account", columnNames = {"trading_account_id"}),
        @UniqueConstraint(name = "uk_mt5_integrations_token_hash", columnNames = {"token_hash"})
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Mt5Integration {

    public enum ConnectionStatus {
        PENDING, CONNECTED, DISCONNECTED, ERROR, REVOKED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "id", length = 36, nullable = false, updatable = false)
    private String id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "trading_account_id", nullable = false, unique = true)
    private TradingAccount tradingAccount;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "token_hash", length = 64, nullable = false, unique = true)
    private String tokenHash;

    @Column(name = "token_prefix", length = 8, nullable = false)
    private String tokenPrefix;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "connection_status", length = 20, nullable = false)
    @Builder.Default
    private ConnectionStatus connectionStatus = ConnectionStatus.PENDING;

    @Column(name = "initial_import_days", nullable = false)
    @Builder.Default
    private int initialImportDays = 90;

    @Column(name = "last_synced_deal_time_msc")
    private Long lastSyncedDealTimeMsc;

    @JdbcType(UnsignedBigIntJdbcType.class)
    @Column(name = "last_synced_deal_ticket", columnDefinition = "BIGINT UNSIGNED")
    private BigInteger lastSyncedDealTicket;

    @Column(name = "last_heartbeat_at_utc")
    private Instant lastHeartbeatAtUtc;

    @Column(name = "last_successful_sync_at_utc")
    private Instant lastSuccessfulSyncAtUtc;

    @Column(name = "last_server_utc_offset_sec")
    private Integer lastServerUtcOffsetSec;

    @Column(name = "ea_version", length = 32)
    private String eaVersion;

    @Column(name = "last_error_code", length = 64)
    private String lastErrorCode;

    @Column(name = "last_error_message", length = 500)
    private String lastErrorMessage;

    @Column(name = "token_revoked_at_utc")
    private Instant tokenRevokedAtUtc;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
