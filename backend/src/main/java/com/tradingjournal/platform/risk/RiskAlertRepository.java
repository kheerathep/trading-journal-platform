package com.tradingjournal.platform.risk;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface RiskAlertRepository extends JpaRepository<RiskAlert, String> {

    boolean existsByRiskRuleIdAndAlertTypeAndPeriodKey(
        String riskRuleId,
        String alertType,
        String periodKey
    );

    boolean existsByRiskRuleId(String riskRuleId);

    @Query("""
        SELECT al
        FROM RiskAlert al
        JOIN FETCH al.tradingAccount a
        JOIN FETCH al.riskRule r
        WHERE al.id = :alertId AND a.user.id = :userId
        """)
    Optional<RiskAlert> findByIdAndUserId(@Param("alertId") String alertId, @Param("userId") String userId);

    @Query("""
        SELECT al
        FROM RiskAlert al
        JOIN FETCH al.tradingAccount a
        JOIN FETCH al.riskRule r
        WHERE al.id = :alertId
        """)
    Optional<RiskAlert> findByIdWithAccountAndRule(@Param("alertId") String alertId);

    @Query("""
        SELECT al
        FROM RiskAlert al
        JOIN FETCH al.tradingAccount a
        JOIN FETCH al.riskRule r
        WHERE a.user.id = :userId
          AND (:accountId IS NULL OR a.id = :accountId)
          AND (:status IS NULL OR al.alertStatus = :status)
        ORDER BY al.triggeredAtUtc DESC, al.id DESC
        """)
    List<RiskAlert> findFilteredByUserId(
        @Param("userId") String userId,
        @Param("accountId") String accountId,
        @Param("status") RiskAlert.AlertStatus status
    );

    List<RiskAlert> findAllByTradingAccountIdOrderByTriggeredAtUtcDesc(String tradingAccountId);
}
