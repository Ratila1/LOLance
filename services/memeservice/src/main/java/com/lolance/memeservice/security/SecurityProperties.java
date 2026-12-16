package com.lolance.memeservice.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

@ConfigurationProperties(prefix = "lolance.security")
public record SecurityProperties(
    ApiKey apiKey,
    String internalToken,
    String adminToken,
    Cors cors
) {
    public SecurityProperties {
        apiKey = apiKey != null ? apiKey : new ApiKey(null, null, null);
        cors = cors != null ? cors : new Cors(null);
    }

    public record ApiKey(
        String mode,
        String exchangeUrl,
        Duration cacheTtl
    ) {
        public ApiKey {
            mode = (mode == null || mode.isBlank()) ? "introspect" : mode.trim();
            exchangeUrl = (exchangeUrl == null || exchangeUrl.isBlank()) ? "http://exchange:8081" : exchangeUrl.trim();
            cacheTtl = cacheTtl != null ? cacheTtl : Duration.ofSeconds(60);
        }
    }

    public record Cors(
        List<String> allowedOrigins
    ) {
        public Cors {
            allowedOrigins = allowedOrigins == null
                ? List.of()
                : allowedOrigins.stream()
                    .filter(origin -> origin != null && !origin.isBlank())
                    .map(String::trim)
                    .toList();
        }
    }
}
