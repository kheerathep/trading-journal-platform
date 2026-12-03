package com.tradingjournal.platform.mt5;

import com.tradingjournal.platform.auth.AuthenticatedUserPrincipal;
import com.tradingjournal.platform.mt5.dto.CreateMt5ConnectionRequest;
import com.tradingjournal.platform.mt5.dto.Mt5ConnectionResponse;
import com.tradingjournal.platform.mt5.dto.Mt5ConnectionTokenResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/mt5/connections")
@RequiredArgsConstructor
public class Mt5ConnectionController {

    private final Mt5ConnectionService mt5ConnectionService;

    @GetMapping
    public ResponseEntity<List<Mt5ConnectionResponse>> listConnections(
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(mt5ConnectionService.listConnections(principal.userId()));
    }

    @GetMapping("/account/{accountId}")
    public ResponseEntity<Mt5ConnectionResponse> getConnectionByAccount(
        @PathVariable String accountId,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(mt5ConnectionService.getConnectionByAccount(accountId, principal.userId()));
    }

    @PostMapping
    public ResponseEntity<Mt5ConnectionTokenResponse> createConnection(
        @Valid @RequestBody CreateMt5ConnectionRequest request,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(mt5ConnectionService.createConnection(principal.userId(), request));
    }

    @PostMapping("/{integrationId}/rotate")
    public ResponseEntity<Mt5ConnectionTokenResponse> rotateToken(
        @PathVariable String integrationId,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(mt5ConnectionService.rotateToken(integrationId, principal.userId()));
    }

    @PostMapping("/{integrationId}/revoke")
    public ResponseEntity<Mt5ConnectionResponse> revokeToken(
        @PathVariable String integrationId,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(mt5ConnectionService.revokeToken(integrationId, principal.userId()));
    }
}
