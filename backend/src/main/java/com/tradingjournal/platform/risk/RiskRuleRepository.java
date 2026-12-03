package com.tradingjournal.platform.risk;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface RiskRuleRepository extends JpaRepository<RiskRule, String> {

    List<RiskRule> findAllByTradingAccountIdAndActiveTrueOrderByCreatedAtAsc(String tradingAccountId);

    List<RiskRule> findAllByTradingAccountIdOrderByCreatedAtAsc(String tradingAccountId);

    boolean existsByTradingAccountIdAndRuleType(String tradingAccountId, RiskRule.RuleType ruleType);

    @Query("""
        SELECT r
        FROM RiskRule r
        JOIN FETCH r.tradingAccount a
        WHERE r.id = :ruleId AND a.user.id = :userId
        """)
    Optional<RiskRule> findByIdAndUserId(@Param("ruleId") String ruleId, @Param("userId") String userId);
}
