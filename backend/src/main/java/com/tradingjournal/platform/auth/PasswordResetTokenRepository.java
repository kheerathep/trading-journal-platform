package com.tradingjournal.platform.auth;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, String> {

    @Query("""
        SELECT t
        FROM PasswordResetToken t
        JOIN FETCH t.user u
        WHERE t.tokenHash = :tokenHash
        """)
    Optional<PasswordResetToken> findByTokenHashWithUser(@Param("tokenHash") String tokenHash);

    @Modifying
    @Query("""
        UPDATE PasswordResetToken t
        SET t.usedAtUtc = :now
        WHERE t.user.id = :userId AND t.usedAtUtc IS NULL
        """)
    int invalidateActiveTokensForUser(@Param("userId") String userId, @Param("now") Instant now);
}
