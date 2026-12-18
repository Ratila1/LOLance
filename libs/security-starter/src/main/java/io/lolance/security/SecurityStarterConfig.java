package io.lolance.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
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
    public ApiKeyAuthenticationFilter apiKeyAuthenticationFilter(
            ApiKeyVerifier verifier,
            ObjectProvider<MeterRegistry> meterRegistryProvider,
            @Value("${spring.application.name:unknown}") String serviceName) {
        return new ApiKeyAuthenticationFilter(verifier, meterRegistryProvider.getIfAvailable(), serviceName);
    }

    @Bean
    public ProblemAuthenticationEntryPoint problemAuthenticationEntryPoint(
            ObjectProvider<MeterRegistry> meterRegistryProvider,
            @Value("${spring.application.name:unknown}") String serviceName) {
        return new ProblemAuthenticationEntryPoint(meterRegistryProvider.getIfAvailable(), serviceName);
    }

    @Bean
    public ProblemAccessDeniedHandler problemAccessDeniedHandler(
            ObjectProvider<MeterRegistry> meterRegistryProvider,
            @Value("${spring.application.name:unknown}") String serviceName) {
        return new ProblemAccessDeniedHandler(meterRegistryProvider.getIfAvailable(), serviceName);
    }

    @Bean
    @ConditionalOnMissingBean(RestClient.Builder.class)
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
            return Optional.empty();
        }
    }

    // Introspect verifier - calls exchange service
    static class IntrospectApiKeyVerifier implements ApiKeyVerifier {
        private final RestClient restClient;
        private final Cache<String, PlayerPrincipal> positiveCache;
        private final Cache<String, Boolean> negativeCache;

        IntrospectApiKeyVerifier(SecurityStarterProperties props, RestClient.Builder builder) {
            var factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout((int) Duration.ofSeconds(1).toMillis());
            factory.setReadTimeout((int) Duration.ofSeconds(2).toMillis());

            this.restClient = builder.clone()
                    .baseUrl(props.apiKey().exchangeUrl())
                    .requestFactory(factory)
                    .build();

            long positiveTtlSeconds = props.apiKey().cacheTtl() != null
                    ? Math.max(1, props.apiKey().cacheTtl().toSeconds())
                    : 60L;
            this.positiveCache = Caffeine.newBuilder()
                    .expireAfterWrite(positiveTtlSeconds, TimeUnit.SECONDS)
                    .maximumSize(10_000)
                    .build();
            this.negativeCache = Caffeine.newBuilder()
                    .expireAfterWrite(5, TimeUnit.SECONDS)
                    .maximumSize(10_000)
                    .build();
        }

        @Override
        public Optional<PlayerPrincipal> verify(String apiKey) {
            PlayerPrincipal cached = positiveCache.getIfPresent(apiKey);
            if (cached != null) {
                return Optional.of(cached);
            }
            if (Boolean.TRUE.equals(negativeCache.getIfPresent(apiKey))) {
                return Optional.empty();
            }
            try {
                var response = restClient.get()
                        .uri("/api/me")
                        .header("X-API-Key", apiKey)
                        .retrieve()
                        .toEntity(PlayerPrincipal.class);

                if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                    positiveCache.put(apiKey, response.getBody());
                    return Optional.of(response.getBody());
                }
                return Optional.empty();
            } catch (HttpClientErrorException ex) {
                HttpStatusCode status = ex.getStatusCode();
                if (status.value() == 401 || status.value() == 403) {
                    negativeCache.put(apiKey, Boolean.TRUE);
                    return Optional.empty();
                }
                throw new AuthBackendUnavailableException("Exchange introspection client error: " + status.value(), ex);
            } catch (Exception e) {
                throw new AuthBackendUnavailableException("Exchange introspection unavailable", e);
            }
        }

        @Override
        public Optional<PlayerPrincipal> verifyBearerToken(String bearerToken) {
            PlayerPrincipal cached = positiveCache.getIfPresent("bearer:" + bearerToken);
            if (cached != null) {
                return Optional.of(cached);
            }
            try {
                var response = restClient.get()
                        .uri("/api/me")
                        .header("Authorization", "Bearer " + bearerToken)
                        .retrieve()
                        .toEntity(PlayerPrincipal.class);

                if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                    positiveCache.put("bearer:" + bearerToken, response.getBody());
                    return Optional.of(response.getBody());
                }
                return Optional.empty();
            } catch (HttpClientErrorException ex) {
                HttpStatusCode status = ex.getStatusCode();
                if (status.value() == 401 || status.value() == 403) {
                    return Optional.empty();
                }
                throw new AuthBackendUnavailableException("Exchange bearer introspection error: " + status.value(), ex);
            } catch (Exception e) {
                throw new AuthBackendUnavailableException("Exchange bearer introspection unavailable", e);
            }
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