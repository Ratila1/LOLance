package io.lolance.exchange.infrastructure.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;

@Configuration
public class CorsConfig {

    @Value("${exchange.cors.allowed-origins:http://localhost:5173,http://localhost:3000}")
    private String[] allowedOrigins;

    @Value("${exchange.cors.allowed-methods:GET,POST,PUT,DELETE,OPTIONS,PATCH}")
    private String[] allowedMethods;

    // Enumerated (never "*"): headers the web UI and API clients actually send.
    // Authorization/Content-Type: web-ui fetch (api/auth.ts). X-API-Key:
    // ApiKeyAuthenticationFilter.HEADER. Idempotency-Key: ExchangeController.
    // X-Admin-Token / X-Internal-Token: AdminTokenFilter / InternalTokenFilter.
    @Value("${exchange.cors.allowed-headers:Authorization,Content-Type,Accept,X-API-Key,Idempotency-Key,X-Admin-Token,X-Internal-Token}")
    private String[] allowedHeaders;

    @Value("${exchange.cors.exposed-headers:X-RateLimit-Limit,X-RateLimit-Remaining,Retry-After}")
    private String[] exposedHeaders;

    // Header-auth API (Bearer / API key), no cookies: credentials off by default.
    @Value("${exchange.cors.allow-credentials:false}")
    private boolean allowCredentials;

    @Value("${exchange.cors.max-age:3600}")
    private long maxAge;

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(Arrays.asList(allowedOrigins));
        config.setAllowedMethods(Arrays.asList(allowedMethods));
        config.setAllowedHeaders(Arrays.asList(allowedHeaders));
        config.setExposedHeaders(Arrays.asList(exposedHeaders));
        config.setAllowCredentials(allowCredentials);
        config.setMaxAge(maxAge);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
