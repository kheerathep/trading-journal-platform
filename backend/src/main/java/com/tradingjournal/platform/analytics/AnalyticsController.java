package com.tradingjournal.platform.analytics;

import com.tradingjournal.platform.analytics.dto.AccountAnalyticsSummaryResponse;
import com.tradingjournal.platform.analytics.dto.EquityCurveResponse;
import com.tradingjournal.platform.analytics.dto.MonthlyCalendarPnlResponse;
import com.tradingjournal.platform.auth.AuthenticatedUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/analytics/accounts/{accountId}")
@RequiredArgsConstructor
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    @GetMapping("/summary")
    public ResponseEntity<AccountAnalyticsSummaryResponse> getSummary(
        @PathVariable String accountId,
        @RequestParam(required = false) Instant from,
        @RequestParam(required = false) Instant to,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(analyticsService.getAccountSummary(accountId, principal.userId(), from, to));
    }

    @GetMapping("/equity-curve")
    public ResponseEntity<EquityCurveResponse> getEquityCurve(
        @PathVariable String accountId,
        @RequestParam(required = false) Instant from,
        @RequestParam(required = false) Instant to,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(analyticsService.getEquityCurve(accountId, principal.userId(), from, to));
    }

    @GetMapping("/calendar")
    public ResponseEntity<MonthlyCalendarPnlResponse> getMonthlyCalendar(
        @PathVariable String accountId,
        @RequestParam(required = false) Integer year,
        @RequestParam(required = false) Integer month,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(analyticsService.getMonthlyCalendar(accountId, principal.userId(), year, month));
    }
}
