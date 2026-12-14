package com.tradingjournal.platform.intelligence;

import com.tradingjournal.platform.auth.AuthenticatedUserPrincipal;
import com.tradingjournal.platform.common.exception.BusinessException;
import com.tradingjournal.platform.intelligence.dto.DailyMartRowResponse;
import com.tradingjournal.platform.intelligence.dto.DataIntelligenceOverviewResponse;
import com.tradingjournal.platform.intelligence.dto.DataQualityReportResponse;
import com.tradingjournal.platform.intelligence.dto.GoldTradeExportRow;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/api/v1/intelligence/accounts/{accountId}")
@RequiredArgsConstructor
public class DataIntelligenceController {

    private static final MediaType TEXT_CSV_UTF8 = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final DataIntelligenceService dataIntelligenceService;

    @GetMapping("/overview")
    public ResponseEntity<DataIntelligenceOverviewResponse> getOverview(
        @PathVariable String accountId,
        @RequestParam(required = false) Instant from,
        @RequestParam(required = false) Instant to,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(
            dataIntelligenceService.getOverview(accountId, principal.userId(), from, to)
        );
    }

    @GetMapping("/data-quality")
    public ResponseEntity<DataQualityReportResponse> getDataQuality(
        @PathVariable String accountId,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(
            dataIntelligenceService.getDataQuality(accountId, principal.userId())
        );
    }

    @GetMapping("/daily-mart")
    public ResponseEntity<List<DailyMartRowResponse>> getDailyMart(
        @PathVariable String accountId,
        @RequestParam(required = false) LocalDate from,
        @RequestParam(required = false) LocalDate to,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(
            dataIntelligenceService.getDailyMart(accountId, principal.userId(), from, to)
        );
    }

    @PostMapping("/refresh")
    public ResponseEntity<DataQualityReportResponse> refreshGoldMart(
        @PathVariable String accountId,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(
            dataIntelligenceService.refreshGoldMart(accountId, principal.userId())
        );
    }

    @GetMapping("/export")
    public ResponseEntity<?> exportGoldTrades(
        @PathVariable String accountId,
        @RequestParam(defaultValue = "csv") String format,
        @RequestParam(required = false) Instant from,
        @RequestParam(required = false) Instant to,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        String normalizedFormat = (format == null || format.isBlank())
            ? "csv"
            : format.trim().toLowerCase(Locale.ROOT);
        String dateSuffix = LocalDate.now(ZoneOffset.UTC).format(DateTimeFormatter.ISO_LOCAL_DATE);

        if ("json".equals(normalizedFormat)) {
            List<GoldTradeExportRow> rows = dataIntelligenceService.exportGoldTradesJson(
                accountId, principal.userId(), from, to
            );
            String filename = "meridian-gold-trades-" + dateSuffix + ".json";
            return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(
                    HttpHeaders.CONTENT_DISPOSITION,
                    ContentDisposition.attachment().filename(filename).build().toString()
                )
                .body(rows);
        }

        if ("csv".equals(normalizedFormat)) {
            byte[] csvBytes = dataIntelligenceService.exportGoldTradesCsv(
                accountId, principal.userId(), from, to
            );
            String filename = "meridian-gold-trades-" + dateSuffix + ".csv";
            return ResponseEntity.ok()
                .contentType(TEXT_CSV_UTF8)
                .header(
                    HttpHeaders.CONTENT_DISPOSITION,
                    ContentDisposition.attachment().filename(filename).build().toString()
                )
                .body(csvBytes);
        }

        throw BusinessException.badRequest("INVALID_EXPORT_FORMAT", "format must be csv or json");
    }
}
