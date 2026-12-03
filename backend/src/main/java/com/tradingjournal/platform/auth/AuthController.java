package com.tradingjournal.platform.auth;

import com.tradingjournal.platform.auth.dto.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.register(request));
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(
        @Valid @RequestBody LoginRequest request,
        HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(authService.login(request, httpRequest.getRemoteAddr()));
    }

    @PostMapping("/login/2fa")
    public ResponseEntity<AuthResponse> verifyTwoFactorLogin(
        @Valid @RequestBody VerifyTwoFactorLoginRequest request,
        HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(authService.verifyTwoFactorLogin(request, httpRequest.getRemoteAddr()));
    }

    @PostMapping("/google")
    public ResponseEntity<AuthResponse> authenticateWithGoogle(
        @Valid @RequestBody GoogleAuthRequest request,
        HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(authService.authenticateWithGoogle(request, httpRequest.getRemoteAddr()));
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<ForgotPasswordResponse> forgotPassword(
        @Valid @RequestBody ForgotPasswordRequest request,
        HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(authService.forgotPassword(request, httpRequest.getRemoteAddr()));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Map<String, String>> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        authService.resetPassword(request);
        return ResponseEntity.ok(Map.of("message", "Password has been reset successfully. You can now sign in."));
    }

    @GetMapping("/me")
    public ResponseEntity<UserProfileResponse> me(@AuthenticationPrincipal AuthenticatedUserPrincipal principal) {
        return ResponseEntity.ok(authService.getProfile(principal.userId()));
    }

    @PostMapping("/2fa/setup")
    public ResponseEntity<TwoFactorSetupResponse> setupTwoFactor(
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(authService.initiateTwoFactorSetup(principal.userId()));
    }

    @PostMapping("/2fa/enable")
    public ResponseEntity<UserProfileResponse> enableTwoFactor(
        @Valid @RequestBody EnableTwoFactorRequest request,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(authService.enableTwoFactor(principal.userId(), request));
    }

    @PostMapping("/2fa/disable")
    public ResponseEntity<UserProfileResponse> disableTwoFactor(
        @Valid @RequestBody DisableTwoFactorRequest request,
        @AuthenticationPrincipal AuthenticatedUserPrincipal principal
    ) {
        return ResponseEntity.ok(authService.disableTwoFactor(principal.userId(), request));
    }
}
