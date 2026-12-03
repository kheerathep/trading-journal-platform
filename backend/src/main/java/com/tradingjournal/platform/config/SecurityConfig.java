package com.tradingjournal.platform.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradingjournal.platform.auth.JwtAuthenticationFilter;
import com.tradingjournal.platform.auth.JwtTokenProvider;
import com.tradingjournal.platform.auth.UserRepository;
import com.tradingjournal.platform.common.exception.ApiErrorResponse;
import com.tradingjournal.platform.common.util.TokenHashUtil;
import com.tradingjournal.platform.mt5.EaTokenAuthenticationFilter;
import com.tradingjournal.platform.mt5.Mt5IntegrationRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfigurationSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(AppSecurityProperties.class)
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtTokenProvider jwtTokenProvider;
    private final UserRepository userRepository;
    private final Mt5IntegrationRepository mt5IntegrationRepository;
    private final TokenHashUtil tokenHashUtil;
    private final CorsConfigurationSource corsConfigurationSource;
    private final ObjectMapper objectMapper;

    @Value("${springdoc.api-docs.enabled:false}")
    private boolean openApiPublic;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    /**
     * Suppresses Spring Boot's default generated in-memory security user password in logs.
     */
    @Bean
    public UserDetailsService noopUserDetailsService() {
        return username -> {
            throw new UsernameNotFoundException("Form-based authentication is disabled");
        };
    }

    @Bean
    @Order(1)
    public SecurityFilterChain eaSyncSecurityFilterChain(HttpSecurity http) throws Exception {
        EaTokenAuthenticationFilter eaFilter = new EaTokenAuthenticationFilter(mt5IntegrationRepository, tokenHashUtil);

        http
            .securityMatcher("/api/v1/mt5/sync/**")
            .csrf(AbstractHttpConfigurer::disable)
            .cors(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint(jsonUnauthorizedEntryPoint("EA_UNAUTHORIZED", "Valid X-Integration-Token is required"))
                .accessDeniedHandler(jsonAccessDeniedHandler())
            )
            .authorizeHttpRequests(auth -> auth
                .anyRequest().authenticated()
            )
            .addFilterBefore(eaFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain webApiSecurityFilterChain(HttpSecurity http) throws Exception {
        JwtAuthenticationFilter jwtFilter = new JwtAuthenticationFilter(jwtTokenProvider, userRepository);

        http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(cors -> cors.configurationSource(corsConfigurationSource))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint(jsonUnauthorizedEntryPoint("UNAUTHORIZED", "Authentication required"))
                .accessDeniedHandler(jsonAccessDeniedHandler())
            )
            .authorizeHttpRequests(auth -> {
                auth.requestMatchers(
                    "/actuator/health",
                    "/api/v1/auth/register",
                    "/api/v1/auth/login",
                    "/api/v1/auth/login/2fa",
                    "/api/v1/auth/google",
                    "/api/v1/auth/forgot-password",
                    "/api/v1/auth/reset-password"
                ).permitAll();
                if (openApiPublic) {
                    auth.requestMatchers(
                        "/v3/api-docs/**",
                        "/swagger-ui/**",
                        "/swagger-ui.html"
                    ).permitAll();
                }
                auth.anyRequest().authenticated();
            })
            .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    private AuthenticationEntryPoint jsonUnauthorizedEntryPoint(String errorCode, String message) {
        return (HttpServletRequest request, HttpServletResponse response, org.springframework.security.core.AuthenticationException ex) ->
            writeJsonError(response, HttpStatus.UNAUTHORIZED, errorCode, message, request.getRequestURI());
    }

    private AccessDeniedHandler jsonAccessDeniedHandler() {
        return (HttpServletRequest request, HttpServletResponse response, org.springframework.security.access.AccessDeniedException ex) ->
            writeJsonError(response, HttpStatus.FORBIDDEN, "FORBIDDEN", "Access denied", request.getRequestURI());
    }

    private void writeJsonError(
        HttpServletResponse response,
        HttpStatus status,
        String errorCode,
        String message,
        String path
    ) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(
            response.getWriter(),
            ApiErrorResponse.of(status.value(), errorCode, message, path)
        );
    }
}
