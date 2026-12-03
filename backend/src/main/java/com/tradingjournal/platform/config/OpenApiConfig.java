package com.tradingjournal.platform.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI tradingJournalOpenApi() {
        final String bearerScheme = "bearerAuth";
        final String eaTokenScheme = "eaIntegrationToken";

        return new OpenAPI()
            .info(new Info()
                .title("Trading Journal Platform API")
                .version("v1")
                .description("REST API for Trading Journal, MT5 Auto Sync, Risk Rule Engine, and AI Analytics"))
            .addSecurityItem(new SecurityRequirement().addList(bearerScheme))
            .components(new Components()
                .addSecuritySchemes(bearerScheme, new SecurityScheme()
                    .name(bearerScheme)
                    .type(SecurityScheme.Type.HTTP)
                    .scheme("bearer")
                    .bearerFormat("JWT"))
                .addSecuritySchemes(eaTokenScheme, new SecurityScheme()
                    .name("X-Integration-Token")
                    .type(SecurityScheme.Type.APIKEY)
                    .in(SecurityScheme.In.HEADER)));
    }
}