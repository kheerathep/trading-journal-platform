package com.tradingjournal.platform.trade;

import com.tradingjournal.platform.account.TradingAccountRepository;
import com.tradingjournal.platform.common.exception.BusinessException;
import com.tradingjournal.platform.trade.dto.PagedTradeResponse;
import com.tradingjournal.platform.trade.dto.TradeDetailResponse;
import com.tradingjournal.platform.trade.dto.TradeSummaryResponse;
import com.tradingjournal.platform.trade.dto.UpdateTradeJournalRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
public class TradeJournalService {

    private final TradeRepository tradeRepository;
    private final TradeDealAllocationRepository allocationRepository;
    private final TradingAccountRepository tradingAccountRepository;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional(readOnly = true)
    public PagedTradeResponse listTrades(
        String userId,
        String accountId,
        String symbol,
        Trade.Status status,
        Trade.Direction direction,
        Instant fromUtc,
        Instant toUtc,
        int page,
        int size
    ) {
        if (accountId != null && !accountId.isBlank()) {
            tradingAccountRepository.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> BusinessException.notFound("Trading account not found"));
        }

        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(100, size));
        String cleanSymbol = (symbol != null && !symbol.isBlank()) ? symbol.trim() : null;
        String cleanAccountId = (accountId != null && !accountId.isBlank()) ? accountId.trim() : null;

        Page<TradeSummaryResponse> result = tradeRepository.findFilteredByUserId(
            userId,
            cleanAccountId,
            cleanSymbol,
            status,
            direction,
            fromUtc,
            toUtc,
            PageRequest.of(safePage, safeSize)
        ).map(TradeSummaryResponse::from);

        return PagedTradeResponse.from(result);
    }

    @Transactional(readOnly = true)
    public TradeDetailResponse getTradeDetail(String tradeId, String userId) {
        Trade trade = tradeRepository.findByIdAndUserId(tradeId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trade not found"));
        List<TradeDealAllocation> allocations = allocationRepository.findAllByTradeIdWithDealOrderByDealTimeAsc(trade.getId());
        return TradeDetailResponse.from(trade, allocations);
    }

    @Transactional
    public TradeDetailResponse updateJournal(String tradeId, String userId, UpdateTradeJournalRequest request) {
        Trade trade = tradeRepository.findByIdAndUserId(tradeId, userId)
            .orElseThrow(() -> BusinessException.notFound("Trade not found"));

        if (!trade.getVersion().equals(request.version())) {
            throw BusinessException.conflict(
                "OPTIMISTIC_LOCK_CONFLICT",
                "Trade was modified concurrently; refresh and retry with latest version"
            );
        }

        if (request.strategyTag() != null) {
            trade.setStrategyTag(trimToNull(request.strategyTag()));
        }
        if (request.emotionTag() != null) {
            trade.setEmotionTag(trimToNull(request.emotionTag()));
        }
        if (request.mistakeTags() != null) {
            trade.setMistakeTags(trimToNull(request.mistakeTags()));
        }
        if (request.journalNotes() != null) {
            trade.setJournalNotes(trimToNull(request.journalNotes()));
        }
        if (request.rating() != null) {
            trade.setRating(request.rating());
        }
        if (request.initialRiskAmount() != null) {
            BigDecimal risk = request.initialRiskAmount().setScale(4, RoundingMode.HALF_UP);
            trade.setInitialRiskAmount(risk);
            if (trade.getStatus() == Trade.Status.CLOSED && risk.compareTo(BigDecimal.ZERO) > 0) {
                trade.setRMultiple(trade.getRealizedNetPnl().divide(risk, 4, RoundingMode.HALF_UP));
            }
        }

        Trade saved = tradeRepository.saveAndFlush(trade);
        eventPublisher.publishEvent(new TradeJournalUpdatedEvent(saved.getTradingAccount().getId(), saved.getId()));
        List<TradeDealAllocation> allocations = allocationRepository.findAllByTradeIdWithDealOrderByDealTimeAsc(saved.getId());
        return TradeDetailResponse.from(saved, allocations);
    }

    private String trimToNull(String value) {
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
