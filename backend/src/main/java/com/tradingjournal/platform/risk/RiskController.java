package com.tradingjournal.platform.risk;

import com.tradingjournal.platform.auth.AuthenticatedUserPrincipal;
import com.tradingjournal.platform.risk.dto.AccountRiskStatusResponse;
import com.tradingjournal.platform.risk.dto.CreateRiskRuleRequest;
import com.tradingjournal.platform.risk.dto.RiskAlertResponse;
import com.tradingjournal.platform.risk.dto.RiskRuleResponse;
import com.tradingjournal.platform.risk.dto.UpdateRiskRuleRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/risk")
@RequiredArgsConstructor
public class RiskController {

    private final RiskRuleEngineService riskRuleEngineService;

    @GetMapping("/accounts/{accountId}/rules")
    public ResponseEntity<List<RiskRuleResponse>> listRules(
        @PathVariable String accountId,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(riskRuleEngineService.listRules(accountId, principal.userId()));
    }

    @GetMapping("/accounts/{accountId}/status")
    public ResponseEntity<AccountRiskStatusResponse> getAccountStatus(
        @PathVariable String accountId,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(riskRuleEngineService.getAccountRiskStatus(accountId, principal.userId()));
    }

    @PostMapping("/accounts/{accountId}/rules")
    public ResponseEntity<RiskRuleResponse> createRule(
        @PathVariable String accountId,
        @Valid @RequestBody CreateRiskRuleRequest request,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(riskRuleEngineService.createRule(accountId, principal.userId(), request));
    }

    @PatchMapping("/rules/{ruleId}")
    public ResponseEntity<RiskRuleResponse> updateRule(
        @PathVariable String ruleId,
        @Valid @RequestBody UpdateRiskRuleRequest request,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(riskRuleEngineService.updateRule(ruleId, principal.userId(), request));
    }

    @DeleteMapping("/rules/{ruleId}")
    public ResponseEntity<Void> deleteRule(
        @PathVariable String ruleId,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        riskRuleEngineService.deleteRule(ruleId, principal.userId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/alerts")
    public ResponseEntity<List<RiskAlertResponse>> listAlerts(
        @RequestParam(required = false) String accountId,
        @RequestParam(required = false) RiskAlert.AlertStatus status,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(riskRuleEngineService.listAlerts(principal.userId(), accountId, status));
    }

    @PostMapping("/alerts/{alertId}/acknowledge")
    public ResponseEntity<RiskAlertResponse> acknowledgeAlert(
        @PathVariable String alertId,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(riskRuleEngineService.acknowledgeAlert(alertId, principal.userId()));
    }
}
