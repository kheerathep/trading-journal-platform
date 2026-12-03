package com.tradingjournal.platform.trade;

import com.tradingjournal.platform.auth.AuthenticatedUserPrincipal;
import com.tradingjournal.platform.trade.dto.PagedTradeResponse;
import com.tradingjournal.platform.trade.dto.RecomputeTradesResponse;
import com.tradingjournal.platform.trade.dto.TradeDetailResponse;
import com.tradingjournal.platform.trade.dto.UpdateTradeJournalRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class TradeController {

    private final TradeJournalService tradeJournalService;
    private final TradeNormalizationService tradeNormalizationService;

    @GetMapping("/trades")
    public ResponseEntity<PagedTradeResponse> listTrades(
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
        @RequestParam(required = false) String accountId,
        @RequestParam(required = false) String symbol,
        @RequestParam(required = false) Trade.Status status,
        @RequestParam(required = false) Trade.Direction direction,
        @RequestParam(required = false) Instant from,
        @RequestParam(required = false) Instant to,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(tradeJournalService.listTrades(
            principal.userId(),
            accountId,
            symbol,
            status,
            direction,
            from,
            to,
            page,
            size
        ));
    }

    @GetMapping("/trades/{tradeId}")
    public ResponseEntity<TradeDetailResponse> getTradeDetail(
        @PathVariable String tradeId,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(tradeJournalService.getTradeDetail(tradeId, principal.userId()));
    }

    @PatchMapping("/trades/{tradeId}/journal")
    public ResponseEntity<TradeDetailResponse> updateJournal(
        @PathVariable String tradeId,
        @Valid @RequestBody UpdateTradeJournalRequest request,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(tradeJournalService.updateJournal(tradeId, principal.userId(), request));
    }

    @PostMapping("/accounts/{accountId}/trades/recompute")
    public ResponseEntity<RecomputeTradesResponse> recomputeAccountTrades(
        @PathVariable String accountId,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(tradeNormalizationService.recomputeAllForAccount(accountId, principal.userId()));
    }
}
