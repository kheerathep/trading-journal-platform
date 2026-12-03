package com.tradingjournal.platform.trade;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface TradeRepository extends JpaRepository<Trade, String> {

    Optional<Trade> findByTradingAccountIdAndMt5PositionIdAndLegNo(
        String tradingAccountId,
        BigInteger mt5PositionId,
        int legNo
    );

    List<Trade> findAllByTradingAccountIdAndMt5PositionIdOrderByLegNoAsc(
        String tradingAccountId,
        BigInteger mt5PositionId
    );

    @Query("""
        SELECT t
        FROM Trade t
        JOIN FETCH t.tradingAccount a
        WHERE t.id = :tradeId AND a.user.id = :userId
        """)
    Optional<Trade> findByIdAndUserId(@Param("tradeId") String tradeId, @Param("userId") String userId);

    @Query(
        value = """
            SELECT t
            FROM Trade t
            JOIN FETCH t.tradingAccount a
            WHERE a.user.id = :userId
              AND (:accountId IS NULL OR a.id = :accountId)
              AND (:symbol IS NULL OR UPPER(t.symbol) = UPPER(:symbol))
              AND (:status IS NULL OR t.status = :status)
              AND (:direction IS NULL OR t.direction = :direction)
              AND (:fromUtc IS NULL OR COALESCE(t.closedAtUtc, t.openedAtUtc, t.createdAt) >= :fromUtc)
              AND (:toUtc IS NULL OR COALESCE(t.closedAtUtc, t.openedAtUtc, t.createdAt) <= :toUtc)
            ORDER BY COALESCE(t.closedAtUtc, t.openedAtUtc, t.createdAt) DESC, t.id DESC
            """,
        countQuery = """
            SELECT COUNT(t)
            FROM Trade t
            WHERE t.tradingAccount.user.id = :userId
              AND (:accountId IS NULL OR t.tradingAccount.id = :accountId)
              AND (:symbol IS NULL OR UPPER(t.symbol) = UPPER(:symbol))
              AND (:status IS NULL OR t.status = :status)
              AND (:direction IS NULL OR t.direction = :direction)
              AND (:fromUtc IS NULL OR COALESCE(t.closedAtUtc, t.openedAtUtc, t.createdAt) >= :fromUtc)
              AND (:toUtc IS NULL OR COALESCE(t.closedAtUtc, t.openedAtUtc, t.createdAt) <= :toUtc)
            """
    )
    Page<Trade> findFilteredByUserId(
        @Param("userId") String userId,
        @Param("accountId") String accountId,
        @Param("symbol") String symbol,
        @Param("status") Trade.Status status,
        @Param("direction") Trade.Direction direction,
        @Param("fromUtc") Instant fromUtc,
        @Param("toUtc") Instant toUtc,
        Pageable pageable
    );

    List<Trade> findAllByTradingAccountIdAndStatusOrderByClosedAtUtcAscIdAsc(
        String tradingAccountId,
        Trade.Status status
    );

    List<Trade> findAllByTradingAccountIdOrderByOpenedAtUtcAscIdAsc(String tradingAccountId);

    long countByTradingAccountId(String tradingAccountId);

    long countByTradingAccountIdAndStatus(String tradingAccountId, Trade.Status status);
}
