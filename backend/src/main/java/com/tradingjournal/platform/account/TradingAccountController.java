package com.tradingjournal.platform.account;

import com.tradingjournal.platform.account.dto.CreateTradingAccountRequest;
import com.tradingjournal.platform.account.dto.TradingAccountResponse;
import com.tradingjournal.platform.account.dto.UpdateTradingAccountRequest;
import com.tradingjournal.platform.auth.AuthenticatedUserPrincipal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/accounts")
@RequiredArgsConstructor
public class TradingAccountController {

    private final TradingAccountService tradingAccountService;

    @GetMapping
    public ResponseEntity<List<TradingAccountResponse>> listAccounts(
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(tradingAccountService.listAccounts(principal.userId()));
    }

    @GetMapping("/{accountId}")
    public ResponseEntity<TradingAccountResponse> getAccount(
        @PathVariable String accountId,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(tradingAccountService.getAccount(accountId, principal.userId()));
    }

    @PostMapping
    public ResponseEntity<TradingAccountResponse> createAccount(
        @Valid @RequestBody CreateTradingAccountRequest request,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(tradingAccountService.createAccount(principal.userId(), request));
    }

    @PatchMapping("/{accountId}")
    public ResponseEntity<TradingAccountResponse> updateAccount(
        @PathVariable String accountId,
        @Valid @RequestBody UpdateTradingAccountRequest request,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(tradingAccountService.updateAccount(accountId, principal.userId(), request));
    }

    @DeleteMapping("/{accountId}")
    public ResponseEntity<Void> archiveAccount(
        @PathVariable String accountId,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        tradingAccountService.archiveAccount(accountId, principal.userId());
        return ResponseEntity.noContent().build();
    }
}
