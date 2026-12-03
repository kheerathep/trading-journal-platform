package com.tradingjournal.platform.trade;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface TradeDealAllocationRepository extends JpaRepository<TradeDealAllocation, String> {

    @Query("""
        SELECT alloc
        FROM TradeDealAllocation alloc
        JOIN FETCH alloc.deal d
        WHERE alloc.trade.id = :tradeId
        ORDER BY d.dealTimeMsc ASC, d.externalDealTicket ASC, alloc.role ASC
        """)
    List<TradeDealAllocation> findAllByTradeIdWithDealOrderByDealTimeAsc(@Param("tradeId") String tradeId);

    void deleteAllByTradeId(String tradeId);
}
