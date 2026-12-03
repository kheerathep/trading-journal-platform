package com.tradingjournal.platform.mt5;

import com.tradingjournal.platform.mt5.dto.HeartbeatRequest;
import com.tradingjournal.platform.mt5.dto.HeartbeatResponse;
import com.tradingjournal.platform.mt5.dto.SyncBatchRequest;
import com.tradingjournal.platform.mt5.dto.SyncBatchResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/mt5/sync")
@RequiredArgsConstructor
public class Mt5SyncController {

    private final Mt5SyncService mt5SyncService;

    @GetMapping("/ping")
    public ResponseEntity<Map<String, String>> ping(@AuthenticationPrincipal EaTokenPrincipal principal) {
        return ResponseEntity.ok(Map.of(
            "status", "OK",
            "tradingAccountId", principal.tradingAccountId(),
            "integrationId", principal.integrationId()
        ));
    }

    @PostMapping("/batches")
    public ResponseEntity<SyncBatchResponse> ingestBatch(
        @AuthenticationPrincipal EaTokenPrincipal principal,
        @Valid @RequestBody SyncBatchRequest request
    ) {
        return ResponseEntity.ok(mt5SyncService.ingestBatch(principal, request));
    }

    @PostMapping("/heartbeat")
    public ResponseEntity<HeartbeatResponse> heartbeat(
        @AuthenticationPrincipal EaTokenPrincipal principal,
        @Valid @RequestBody HeartbeatRequest request
    ) {
        return ResponseEntity.ok(mt5SyncService.recordHeartbeat(principal, request));
    }
}
