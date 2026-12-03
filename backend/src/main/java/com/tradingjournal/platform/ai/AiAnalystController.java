package com.tradingjournal.platform.ai;

import com.tradingjournal.platform.auth.AuthenticatedUserPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/ai/accounts/{accountId}")
@RequiredArgsConstructor
public class AiAnalystController {

    private final RiskDigestAgentService riskDigestAgentService;

    public record AskAnalystRequest(
        @NotBlank(message = "Question is required")
        @Size(max = 1000, message = "Question must not exceed 1000 characters")
        String question
    ) {
    }

    @PostMapping("/digest")
    public ResponseEntity<RiskDigestAgentService.DigestResponse> generateDigest(
        @PathVariable String accountId,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(riskDigestAgentService.generateAccountDigest(accountId, principal.userId()));
    }

    @PostMapping("/ask")
    public ResponseEntity<RiskDigestAgentService.DigestResponse> ask(
        @PathVariable String accountId,
        @Valid @RequestBody AskAnalystRequest request,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(riskDigestAgentService.askAnalyst(accountId, principal.userId(), request.question()));
    }
}
