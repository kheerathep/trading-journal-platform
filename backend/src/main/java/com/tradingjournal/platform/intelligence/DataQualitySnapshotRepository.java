package com.tradingjournal.platform.intelligence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DataQualitySnapshotRepository extends JpaRepository<DataQualitySnapshot, String> {

    List<DataQualitySnapshot> findTop10ByTradingAccountIdOrderByEvaluatedAtUtcDesc(String tradingAccountId);

    Optional<DataQualitySnapshot> findTopByTradingAccountIdOrderByEvaluatedAtUtcDesc(String tradingAccountId);

    long countByTradingAccountId(String tradingAccountId);
}
