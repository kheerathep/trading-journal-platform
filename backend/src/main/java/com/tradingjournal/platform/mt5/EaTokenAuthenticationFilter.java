package com.tradingjournal.platform.mt5;

import com.tradingjournal.platform.account.TradingAccount;
import com.tradingjournal.platform.auth.User;
import com.tradingjournal.platform.common.util.TokenHashUtil;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Intentionally NOT a @Component bean so Spring Boot does not auto-register it
 * into the global servlet filter chain; wired solely in the @Order(1) /api/v1/mt5/sync/** SecurityFilterChain.
 */
public class EaTokenAuthenticationFilter extends OncePerRequestFilter {

    public static final String INTEGRATION_TOKEN_HEADER = "X-Integration-Token";

    private final Mt5IntegrationRepository mt5IntegrationRepository;
    private final TokenHashUtil tokenHashUtil;

    public EaTokenAuthenticationFilter(
        Mt5IntegrationRepository mt5IntegrationRepository,
        TokenHashUtil tokenHashUtil
    ) {
        this.mt5IntegrationRepository = mt5IntegrationRepository;
        this.tokenHashUtil = tokenHashUtil;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        String rawToken = request.getHeader(INTEGRATION_TOKEN_HEADER);
        if (rawToken != null && !rawToken.isBlank()) {
            String tokenHash = tokenHashUtil.sha256Hex(rawToken.trim());
            mt5IntegrationRepository.findByTokenHashWithAccountAndUser(tokenHash)
                .filter(this::isActiveIntegration)
                .ifPresent(integration -> {
                    TradingAccount account = integration.getTradingAccount();
                    EaTokenPrincipal principal = new EaTokenPrincipal(
                        integration.getId(),
                        account.getId(),
                        account.getUser().getId()
                    );
                    var authentication = new UsernamePasswordAuthenticationToken(
                        principal,
                        null,
                        List.of(new SimpleGrantedAuthority("ROLE_EA_SYNC"))
                    );
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                });
        }

        filterChain.doFilter(request, response);
    }

    private boolean isActiveIntegration(Mt5Integration integration) {
        if (integration.getConnectionStatus() == Mt5Integration.ConnectionStatus.REVOKED) {
            return false;
        }
        if (integration.getTokenRevokedAtUtc() != null) {
            return false;
        }
        TradingAccount account = integration.getTradingAccount();
        if (account == null || account.getAccountStatus() != TradingAccount.AccountStatus.ACTIVE) {
            return false;
        }
        User user = account.getUser();
        return user != null && user.getStatus() == User.Status.ACTIVE;
    }
}
