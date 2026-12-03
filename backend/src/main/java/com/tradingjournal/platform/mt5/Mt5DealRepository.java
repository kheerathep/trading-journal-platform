package com.tradingjournal.platform.mt5;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigInteger;
import java.util.Collection;
import java.util.List;
import java.util.Set;

public interface Mt5DealRepository extends JpaRepository<Mt5Deal, String> {

    @Query("""
        SELECT d.externalDealTicket
        FROM Mt5Deal d
        WHERE d.tradingAccount.id = :accountId
          AND d.externalDealTicket IN :tickets
        """)
    Set<BigInteger> findExistingTicketsByAccountIdAndTicketIn(
        @Param("accountId") String accountId,
        @Param("tickets") Collection<BigInteger> tickets
    );

    long countByTradingAccountId(String tradingAccountId);

    boolean existsByTradingAccountId(String tradingAccountId);

    boolean existsByTradingAccountIdAndTradingDealTrue(String tradingAccountId);

    List<Mt5Deal> findAllByTradingAccountIdOrderByDealTimeMscAscExternalDealTicketAsc(String tradingAccountId);

    List<Mt5Deal> findAllByTradingAccountIdAndTradingDealTrueAndExternalPositionIdOrderByDealTimeMscAscExternalDealTicketAsc(
        String tradingAccountId,
        BigInteger externalPositionId
    );

    @Query("""
        SELECT DISTINCT d.externalPositionId
        FROM Mt5Deal d
        WHERE d.tradingAccount.id = :accountId
          AND d.tradingDeal = true
          AND d.externalPositionId IS NOT NULL
        ORDER BY d.externalPositionId ASC
        """)
    List<BigInteger> findDistinctTradingPositionIdsByAccountId(@Param("accountId") String accountId);

    List<Mt5Deal> findAllByTradingAccountIdAndDealTypeOrderByDealTimeUtcAscExternalDealTicketAsc(
        String tradingAccountId,
        Mt5Deal.DealType dealType
    );

    @Query("""
        SELECT MIN(d.dealTimeUtc)
        FROM Mt5Deal d
        WHERE d.tradingAccount.id = :accountId
          AND d.tradingDeal = true
        """)
    java.util.Optional<java.time.Instant> findEarliestTradingDealTimeUtc(@Param("accountId") String accountId);
}
