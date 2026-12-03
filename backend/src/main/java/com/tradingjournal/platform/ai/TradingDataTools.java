package com.tradingjournal.platform.ai;

import com.tradingjournal.platform.analytics.AnalyticsService;
import com.tradingjournal.platform.analytics.dto.AccountAnalyticsSummaryResponse;
import com.tradingjournal.platform.risk.RiskAlert;
import com.tradingjournal.platform.risk.RiskAlertRepository;
import com.tradingjournal.platform.trade.Trade;
import com.tradingjournal.platform.trade.TradeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * Strictly read-only, server-bound data tools for digest & AI analyst layers.
 * {@code tradingAccountId} is always bound server-side (never chosen by an LLM),
 * free-form SQL is forbidden, and untrusted user/broker text is delimited safely.
 */
@Component
@RequiredArgsConstructor
public class TradingDataTools {

    private static final int MAX_RECENT_TRADES = 20;
    private static final int MAX_NOTE_LENGTH = 240;

    private final AnalyticsService analyticsService;
    private final TradeRepository tradeRepository;
    private final RiskAlertRepository riskAlertRepository;

    @Transactional(readOnly = true)
    public AccountAnalyticsSummaryResponse getPerformanceSummary(String tradingAccountId) {
        return analyticsService.getAccountSummaryInternal(tradingAccountId, null, null);
    }

    @Transactional(readOnly = true)
    public List<SanitizedTradeSnapshot> getRecentClosedTrades(String tradingAccountId, int limit) {
        int safeLimit = Math.max(1, Math.min(MAX_RECENT_TRADES, limit));
        List<Trade> closed = tradeRepository.findAllByTradingAccountIdAndStatusOrderByClosedAtUtcAscIdAsc(
            tradingAccountId, Trade.Status.CLOSED
        );
        if (closed.isEmpty()) {
            return List.of();
        }
        int fromIdx = Math.max(0, closed.size() - safeLimit);
        List<SanitizedTradeSnapshot> snapshots = new ArrayList<>();
        for (int i = closed.size() - 1; i >= fromIdx; i--) {
            Trade t = closed.get(i);
            snapshots.add(new SanitizedTradeSnapshot(
                t.getId(),
                t.getSymbol(),
                t.getDirection().name(),
                t.getRealizedNetPnl(),
                t.getClosedAtUtc(),
                t.getStrategyTag(),
                t.getMistakeTags(),
                wrapUntrustedText(t.getJournalNotes())
            ));
        }
        return snapshots;
    }

    @Transactional(readOnly = true)
    public Map<String, Integer> getTopMistakeTags(String tradingAccountId) {
        List<Trade> closed = tradeRepository.findAllByTradingAccountIdAndStatusOrderByClosedAtUtcAscIdAsc(
            tradingAccountId, Trade.Status.CLOSED
        );
        Map<String, Integer> counts = new HashMap<>();
        for (Trade t : closed) {
            if (t.getMistakeTags() == null || t.getMistakeTags().isBlank()) {
                continue;
            }
            for (String part : t.getMistakeTags().split(",")) {
                String tag = part.trim();
                if (!tag.isEmpty()) {
                    counts.merge(tag, 1, Integer::sum);
                }
            }
        }
        return counts.entrySet().stream()
            .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry::getKey))
            .limit(5)
            .collect(LinkedHashMap::new, (m, e) -> m.put(e.getKey(), e.getValue()), Map::putAll);
    }

    @Transactional(readOnly = true)
    public long getOpenAlertCount(String tradingAccountId) {
        return riskAlertRepository.findAllByTradingAccountIdOrderByTriggeredAtUtcDesc(tradingAccountId)
            .stream()
            .filter(a -> a.getAlertStatus() == RiskAlert.AlertStatus.OPEN)
            .count();
    }

    /**
     * Wraps trader notes or broker comments as untrusted data to mitigate prompt injection.
     */
    public String wrapUntrustedText(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String sanitized = raw.replaceAll("[\\p{Cntrl}&&[^\n\t]]", " ")
            .replace("</untrusted_user_data>", "[redacted-tag]")
            .trim();
        if (sanitized.length() > MAX_NOTE_LENGTH) {
            sanitized = sanitized.substring(0, MAX_NOTE_LENGTH) + "...";
        }
        return "<untrusted_user_data>" + sanitized + "</untrusted_user_data>";
    }

    public record SanitizedTradeSnapshot(
        String tradeId,
        String symbol,
        String direction,
        BigDecimal realizedNetPnl,
        Instant closedAtUtc,
        String strategyTag,
        String mistakeTags,
        String untrustedJournalNotes
    ) {
    }
}
