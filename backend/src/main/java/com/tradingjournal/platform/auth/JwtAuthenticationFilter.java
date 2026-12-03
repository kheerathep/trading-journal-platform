package com.tradingjournal.platform.auth;

import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Intentionally NOT a @Component bean so Spring Boot does not auto-register it
 * into the global servlet filter chain; wired solely in the @Order(2) web SecurityFilterChain.
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenProvider jwtTokenProvider;
    private final UserRepository userRepository;

    public JwtAuthenticationFilter(JwtTokenProvider jwtTokenProvider, UserRepository userRepository) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.userRepository = userRepository;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader != null && authHeader.startsWith(BEARER_PREFIX)) {
            String rawJwt = authHeader.substring(BEARER_PREFIX.length()).trim();
            if (!rawJwt.isEmpty()) {
                Optional<Claims> claimsOpt = jwtTokenProvider.parseAndValidate(rawJwt);
                if (claimsOpt.isPresent()) {
                    String userId = claimsOpt.get().getSubject();
                    userRepository.findById(userId)
                        .filter(user -> user.getStatus() == User.Status.ACTIVE)
                        .ifPresent(user -> {
                            AuthenticatedUserPrincipal principal = new AuthenticatedUserPrincipal(
                                user.getId(),
                                user.getEmail(),
                                user.getRole()
                            );
                            var authentication = new UsernamePasswordAuthenticationToken(
                                principal,
                                null,
                                List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()))
                            );
                            SecurityContextHolder.getContext().setAuthentication(authentication);
                        });
                }
            }
        }

        filterChain.doFilter(request, response);
    }
}
