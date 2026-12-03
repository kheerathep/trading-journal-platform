package com.tradingjournal.platform.trade.dto;

import org.springframework.data.domain.Page;

import java.util.List;

public record PagedTradeResponse(
    List<TradeSummaryResponse> content,
    int page,
    int size,
    int totalElements,
    int totalPages
) {
    public static PagedTradeResponse from(Page<TradeSummaryResponse> page) {
        return new PagedTradeResponse(
            page.getContent(),
            page.getNumber(),
            page.getSize(),
            Math.toIntExact(page.getTotalElements()),
            page.getTotalPages()
        );
    }
}
