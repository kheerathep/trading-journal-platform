package com.tradingjournal.platform.account;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TradingAccountRepository extends JpaRepository<TradingAccount, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM TradingAccount a WHERE a.id = :id")
    Optional<TradingAccount> findByIdForUpdate(@Param("id") String id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM TradingAccount a WHERE a.id = :id AND a.user.id = :userId")
    Optional<TradingAccount> findByIdAndUserIdForUpdate(@Param("id") String id, @Param("userId") String userId);

    List<TradingAccount> findAllByUserIdOrderByCreatedAtDesc(String userId);

    Optional<TradingAccount> findByIdAndUserId(String id, String userId);

    boolean existsByUserIdAndMt5ServerAndMt5LoginHash(String userId, String mt5Server, String mt5LoginHash);

    boolean existsByUserIdAndMt5ServerAndMt5LoginHashAndIdNot(
        String userId,
        String mt5Server,
        String mt5LoginHash,
        String id
    );
}
