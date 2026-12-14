package com.tradingjournal.platform.intelligence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;

public interface FactDailyTradingMetricRepository extends JpaRepository<FactDailyTradingMetric, String> {

    List<FactDailyTradingMetric> findAllByTradingAccountIdOrderByTradeDateLocalAsc(String tradingAccountId);

    List<FactDailyTradingMetric> findAllByTradingAccountIdAndTradeDateLocalBetweenOrderByTradeDateLocalAsc(
        String tradingAccountId,
        LocalDate fromDate,
        LocalDate toDate
    );

    long countByTradingAccountId(String tradingAccountId);
}
