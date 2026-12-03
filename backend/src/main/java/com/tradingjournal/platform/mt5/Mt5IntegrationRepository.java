package com.tradingjournal.platform.mt5;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface Mt5IntegrationRepository extends JpaRepository<Mt5Integration, String> {

    @Query("""
        SELECT i
        FROM Mt5Integration i
        JOIN FETCH i.tradingAccount a
        JOIN FETCH a.user u
        WHERE i.tokenHash = :tokenHash
        """)
    Optional<Mt5Integration> findByTokenHashWithAccountAndUser(@Param("tokenHash") String tokenHash);

    @Query("""
        SELECT i
        FROM Mt5Integration i
        JOIN FETCH i.tradingAccount a
        WHERE a.user.id = :userId
        ORDER BY i.createdAt DESC
        """)
    List<Mt5Integration> findAllByUserIdOrderByCreatedAtDesc(@Param("userId") String userId);

    @Query("""
        SELECT i
        FROM Mt5Integration i
        JOIN FETCH i.tradingAccount a
        WHERE i.id = :integrationId AND a.user.id = :userId
        """)
    Optional<Mt5Integration> findByIdAndUserId(
        @Param("integrationId") String integrationId,
        @Param("userId") String userId
    );

    @Query("""
        SELECT i
        FROM Mt5Integration i
        JOIN FETCH i.tradingAccount a
        WHERE a.id = :accountId AND a.user.id = :userId
        """)
    Optional<Mt5Integration> findByTradingAccountIdAndUserId(
        @Param("accountId") String accountId,
        @Param("userId") String userId
    );

    Optional<Mt5Integration> findByTradingAccountId(String tradingAccountId);
}
