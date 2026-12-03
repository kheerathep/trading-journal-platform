package com.tradingjournal.platform.ai;

import com.tradingjournal.platform.analytics.dto.AccountAnalyticsSummaryResponse;
import com.tradingjournal.platform.risk.RiskAlert;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Deterministic, DB-grounded digest implementation (shipped first per Phase 4 spec & Decision Gate 2).
 */
@Component
@RequiredArgsConstructor
public class TemplateDigestGenerator implements DigestGenerator {

    private final TradingDataTools tradingDataTools;

    @Override
    public String mode() {
        return "template";
    }

    @Override
    public String generateAlertDigest(String tradingAccountId, RiskAlert alert) {
        AccountAnalyticsSummaryResponse stats = tradingDataTools.getPerformanceSummary(tradingAccountId);
        List<TradingDataTools.SanitizedTradeSnapshot> recent = tradingDataTools.getRecentClosedTrades(tradingAccountId, 5);
        Map<String, Integer> topMistakes = tradingDataTools.getTopMistakeTags(tradingAccountId);

        StringBuilder sb = new StringBuilder();
        sb.append("Risk Alert Summary (").append(alert.getSeverity()).append(" - ")
            .append(alert.getRiskRule().getRuleType()).append("): ")
            .append(alert.getDetails()).append("\n");

        sb.append(String.format(
            "Account Stats (Closed=%d, Incomplete=%d): Win Rate=%s%%, Profit Factor=%s, Net PnL=%s, Max Drawdown=%s%%.%n",
            stats.totalClosedTrades(),
            stats.incompleteTrades(),
            stats.winRatePct().toPlainString(),
            stats.profitFactor() != null ? stats.profitFactor().toPlainString() : "N/A",
            stats.netPnl().toPlainString(),
            stats.maxDrawdownPct().toPlainString()
        ));

        List<TradingDataTools.SanitizedTradeSnapshot> recentLosses = recent.stream()
            .filter(t -> t.realizedNetPnl().compareTo(BigDecimal.ZERO) < 0)
            .toList();
        if (!recentLosses.isEmpty()) {
            String lossList = recentLosses.stream()
                .map(t -> t.symbol() + " (" + t.direction() + " " + t.realizedNetPnl().toPlainString() + ")")
                .collect(Collectors.joining(", "));
            sb.append("Recent losing trades: ").append(lossList).append(".\n");
        }

        if (!topMistakes.isEmpty()) {
            String mistakes = topMistakes.entrySet().stream()
                .map(e -> e.getKey() + " x" + e.getValue())
                .collect(Collectors.joining(", "));
            sb.append("Frequent mistake tags: ").append(mistakes).append(".\n");
        }

        sb.append("Recommended action: Pause new entries for the current period and review recent executions before resuming.");
        return sb.toString();
    }

    @Override
    public String generateAccountDigest(String tradingAccountId) {
        AccountAnalyticsSummaryResponse stats = tradingDataTools.getPerformanceSummary(tradingAccountId);
        Map<String, Integer> topMistakes = tradingDataTools.getTopMistakeTags(tradingAccountId);
        long openAlerts = tradingDataTools.getOpenAlertCount(tradingAccountId);

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(
            "Portfolio Digest: %d closed trades (%d wins / %d losses / %d breakeven, %d incomplete excluded).%n",
            stats.totalClosedTrades(),
            stats.winningTrades(),
            stats.losingTrades(),
            stats.breakevenTrades(),
            stats.incompleteTrades()
        ));
        sb.append(String.format(
            "Metrics: Win Rate=%s%%, Profit Factor=%s, Expectancy=%s, Net PnL=%s, Max Drawdown=%s%%, Open Risk Alerts=%d.%n",
            stats.winRatePct().toPlainString(),
            stats.profitFactor() != null ? stats.profitFactor().toPlainString() : "N/A",
            stats.expectancy().toPlainString(),
            stats.netPnl().toPlainString(),
            stats.maxDrawdownPct().toPlainString(),
            openAlerts
        ));
        if (!topMistakes.isEmpty()) {
            String mistakes = topMistakes.entrySet().stream()
                .map(e -> e.getKey() + " x" + e.getValue())
                .collect(Collectors.joining(", "));
            sb.append("Top mistake tags: ").append(mistakes).append(".");
        } else {
            sb.append("No recurring mistake tags logged yet.");
        }
        return sb.toString();
    }

    @Override
    public String answerQuestion(String tradingAccountId, String question) {
        String digest = generateAccountDigest(tradingAccountId);
        return "Deterministic DB Analyst Summary (mode=template):\n" + digest;
    }
}
