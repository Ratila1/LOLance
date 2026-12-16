package io.lolance.security;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@Configuration
@EnableConfigurationProperties(SecurityStarterProperties.class)
public class SecurityStarterConfig {

    @Bean
    public StaticTokenFilter staticTokenFilter(SecurityStarterProperties props) {
        return new StaticTokenFilter(props.internalToken(), props.adminToken());
    }

    @Bean
    public ApiKeyVerifier apiKeyVerifier(SecurityStarterProperties props, RestClient.Builder restClientBuilder) {
        return switch (props.apiKey().mode()) {
            case "local" -> new LocalApiKeyVerifier();
            case "introspect" -> new IntrospectApiKeyVerifier(props, restClientBuilder);
            case "disabled" -> new DisabledApiKeyVerifier();
            default -> throw new IllegalStateException("Unknown api-key mode: " + props.apiKey().mode());
        };
    }

    @Bean
    public ApiKeyAuthenticationFilter apiKeyAuthenticationFilter(ApiKeyVerifier verifier) {
        return new ApiKeyAuthenticationFilter(verifier);
    }

    @Bean
    public ProblemAuthenticationEntryPoint problemAuthenticationEntryPoint() {
        return new ProblemAuthenticationEntryPoint();
    }

    @Bean
    public ProblemAccessDeniedHandler problemAccessDeniedHandler() {
        return new ProblemAccessDeniedHandler();
    }

    @Bean
    public RestClient.Builder restClientBuilder() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) Duration.ofSeconds(2).toMillis());
        factory.setReadTimeout((int) Duration.ofSeconds(5).toMillis());
        return RestClient.builder().requestFactory(factory);
    }

    // Local verifier - only for exchange service
    static class LocalApiKeyVerifier implements ApiKeyVerifier {
        @Override
        public Optional<PlayerPrincipal> verify(String apiKey) {
            // Implementation would look up in local DB
            // Only used by exchange-service
            return Optional.empty();
        }
    }

    // Introspect verifier - calls exchange service
    static class IntrospectApiKeyVerifier implements ApiKeyVerifier {
        private final SecurityStarterProperties props;
        private final RestClient restClient;
        private final com.github.benmanes.caffeine.cache.Cache<String, Optional<PlayerPrincipal>> cache;

        IntrospectApiKeyVerifier(SecurityStarterProperties props, RestClient.Builder builder) {
            this.props = props;
            this.restClient = builder.baseUrl(props.apiKey().exchangeUrl()).build();
            this.cache = Caffeine.newBuilder()
                    .expireAfterWrite(props.apiKey().cacheTtl().toSeconds(), TimeUnit.SECONDS)
                    .maximumSize(10_000)
                    .build();
        }

        @Override
        public Optional<PlayerPrincipal> verify(String apiKey) {
            return cache.get(apiKey, key -> {
                try {
                    var response = restClient.get()
                            .uri("/api/me")
                            .header("X-API-Key", key)
                            .retrieve()
                            .toEntity(PlayerPrincipal.class);
                    
                    if (response.getStatusCode().is2xxSuccessful()) {
                        return Optional.ofNullable(response.getBody());
                    }
                } catch (Exception e) {
                    // Cache negative result for shorter time
                }
                return Optional.empty();
            });
        }
    }

    // Disabled verifier - for tests
    static class DisabledApiKeyVerifier implements ApiKeyVerifier {
        @Override
        public Optional<PlayerPrincipal> verify(String apiKey) {
            return Optional.empty();
        }
    }
}