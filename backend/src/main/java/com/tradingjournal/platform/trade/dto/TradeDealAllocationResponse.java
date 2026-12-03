package com.tradingjournal.platform.trade.dto;

import com.tradingjournal.platform.mt5.Mt5Deal;
import com.tradingjournal.platform.trade.TradeDealAllocation;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;

public record TradeDealAllocationResponse(
    String id,
    String dealId,
    BigInteger externalDealTicket,
    Mt5Deal.DealType dealType,
    Mt5Deal.EntryType entryType,
    TradeDealAllocation.Role role,
    BigDecimal volume,
    BigDecimal price,
    BigDecimal profit,
    BigDecimal commission,
    BigDecimal swap,
    BigDecimal fee,
    Instant dealTimeUtc,
    String comment
) {
    public static TradeDealAllocationResponse from(TradeDealAllocation alloc) {
        Mt5Deal deal = alloc.getDeal();
        return new TradeDealAllocationResponse(
            alloc.getId(),
            deal.getId(),
            deal.getExternalDealTicket(),
            deal.getDealType(),
            deal.getEntryType(),
            alloc.getRole(),
            alloc.getVolume(),
            deal.getPrice(),
            alloc.getProfit(),
            alloc.getCommission(),
            alloc.getSwap(),
            alloc.getFee(),
            deal.getDealTimeUtc(),
            deal.getComment()
        );
    }
}
