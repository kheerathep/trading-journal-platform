package com.tradingjournal.platform.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tradingjournal.platform.auth.JwtTokenProvider;
import com.tradingjournal.platform.auth.UserRepository;
import com.tradingjournal.platform.common.util.TokenHashUtil;
import com.tradingjournal.platform.mt5.Mt5IntegrationRepository;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class Phase1ConfigHardeningTest {

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Configuration
    @EnableConfigurationProperties(AppSecurityProperties.class)
    static class SecurityPropsTestConfig {
    }

    @Test
    void requestBodyFilterRejectsOversizedContentLengthWith413() throws Exception {
        RequestBodySizeLimitFilter filter = new RequestBodySizeLimitFilter(16, objectMapper);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/mt5/sync/batches");
        request.setContent("01234567890123456789".getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();

        FilterChain chain = (req, res) -> {
            throw new AssertionError("Filter chain must not be called when Content-Length exceeds limit");
        };

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE.value());
        assertThat(response.getContentAsString()).contains("PAYLOAD_TOO_LARGE");
    }

    @Test
    void requestBodyFilterRejectsOversizedChunkedStreamWith413() throws Exception {
        RequestBodySizeLimitFilter filter = new RequestBodySizeLimitFilter(16, objectMapper);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/mt5/sync/batches") {
            @Override
            public long getContentLengthLong() {
                return -1L;
            }
        };
        request.setContent("01234567890123456789".getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();

        FilterChain chain = (req, res) -> req.getInputStream().readAllBytes();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE.value());
        assertThat(response.getContentAsString()).contains("PAYLOAD_TOO_LARGE");
    }

    @Test
    void requestBodyFilterAllowsPayloadWithinLimit() throws Exception {
        RequestBodySizeLimitFilter filter = new RequestBodySizeLimitFilter(64, objectMapper);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/mt5/sync/batches");
        byte[] payload = "{\"deals\":[]}".getBytes(StandardCharsets.UTF_8);
        request.setContent(payload);
        MockHttpServletResponse response = new MockHttpServletResponse();

        FilterChain chain = (req, res) -> {
            byte[] read = req.getInputStream().readAllBytes();
            assertThat(read).isEqualTo(payload);
        };

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
    }

    @Test
    void securityPropertiesFailFastWhenSecretsAreMissing() {
        new ApplicationContextRunner()
            .withUserConfiguration(SecurityPropsTestConfig.class)
            .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void securityPropertiesFailFastWhenJwtSecretTooShort() {
        new ApplicationContextRunner()
            .withUserConfiguration(SecurityPropsTestConfig.class)
            .withPropertyValues(
                "app.security.jwt.secret=too-short",
                "app.security.mt5-login-pepper=0123456789abcdef"
            )
            .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void securityPropertiesFailFastWhenMt5PepperTooShort() {
        new ApplicationContextRunner()
            .withUserConfiguration(SecurityPropsTestConfig.class)
            .withPropertyValues(
                "app.security.jwt.secret=01234567890123456789012345678901",
                "app.security.mt5-login-pepper=too-short"
            )
            .run(context -> assertThat(context).hasFailed());
    }

    @Configuration
    @EnableWebMvc
    static class SecurityChainTestConfig {
        @Bean JwtTokenProvider jwtTokenProvider() { return mock(JwtTokenProvider.class); }
        @Bean UserRepository userRepository() { return mock(UserRepository.class); }
        @Bean Mt5IntegrationRepository mt5IntegrationRepository() { return mock(Mt5IntegrationRepository.class); }
        @Bean TokenHashUtil tokenHashUtil() { return mock(TokenHashUtil.class); }
        @Bean CorsConfigurationSource corsConfigurationSource() { return request -> null; }
        @Bean ObjectMapper objectMapper() { return new ObjectMapper().registerModule(new JavaTimeModule()); }
        @Bean ProbeController probeController() { return new ProbeController(); }
    }

    @RestController
    static class ProbeController {
        @GetMapping("/actuator/health")
        public String health() { return "UP"; }

        @GetMapping("/v3/api-docs")
        public String apiDocs() { return "{}"; }

        @GetMapping("/swagger-ui.html")
        public String swaggerUi() { return "html"; }
    }

    @Test
    void openApiAndSwaggerRequireAuthenticationWhenSpringdocDisabledByDefault() {
        new WebApplicationContextRunner()
            .withUserConfiguration(SecurityChainTestConfig.class, SecurityConfig.class)
            .withPropertyValues(
                "app.security.jwt.secret=01234567890123456789012345678901",
                "app.security.mt5-login-pepper=0123456789abcdef"
            )
            .run(context -> {
                assertThat(context).hasNotFailed();
                MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

                mvc.perform(get("/actuator/health"))
                    .andExpect(status().isOk());

                mvc.perform(get("/v3/api-docs"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

                mvc.perform(get("/swagger-ui.html"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
            });
    }

    @Test
    void securityPropertiesBindWhenValidSecretsProvided() {
        new ApplicationContextRunner()
            .withUserConfiguration(SecurityPropsTestConfig.class)
            .withPropertyValues(
                "app.security.jwt.secret=01234567890123456789012345678901",
                "app.security.mt5-login-pepper=0123456789abcdef"
            )
            .run(context -> {
                assertThat(context).hasNotFailed();
                AppSecurityProperties props = context.getBean(AppSecurityProperties.class);
                assertThat(props.getJwt().getAccessExpirationMs()).isEqualTo(7_200_000L);
            });
    }
}
