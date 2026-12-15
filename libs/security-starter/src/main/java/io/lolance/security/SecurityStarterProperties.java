package io.lolance.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("lolance.security")
public record SecurityStarterProperties(
        ApiKey apiKey,
        String internalToken,
        String adminToken,
        Cors cors
) {
    public record ApiKey(
            String mode, // local | introspect | disabled
            String exchangeUrl,
            boolean require,
            Duration cacheTtl
    ) {}

    public record Cors(
            java.util.List<String> allowedOrigins
    ) {}
}