package io.lolance.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Configuration
@EnableConfigurationProperties(SecurityStarterProperties.class)
public class SecurityStarterConfig {

    @Bean
    public StaticTokenFilter staticTokenFilter(
            SecurityStarterProperties props,
            ObjectProvider<MeterRegistry> meterRegistryProvider,
            @Value("${spring.application.name:unknown}") String serviceName) {
        return new StaticTokenFilter(
                props.internalToken(),
                props.adminToken(),
                meterRegistryProvider.getIfAvailable(),
                serviceName);
    }

    @Bean
    public FilterRegistrationBean<StaticTokenFilter> staticTokenFilterRegistration(StaticTokenFilter filter) {
        var registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    @ConditionalOnMissingBean(ApiKeyVerifier.class)
    public ApiKeyVerifier apiKeyVerifier(SecurityStarterProperties props,
                                         ObjectProvider<RestClient.Builder> restClientBuilderProvider) {
        return switch (props.apiKey().mode()) {
            case "local" -> throw new IllegalStateException(
                    "api-key mode 'local' requires a service-provided ApiKeyVerifier bean");
            case "introspect" -> new IntrospectApiKeyVerifier(
                    props, restClientBuilderProvider.getIfAvailable(RestClient::builder));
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
    public FilterRegistrationBean<ApiKeyAuthenticationFilter> apiKeyAuthenticationFilterRegistration(
            ApiKeyAuthenticationFilter filter) {
        var registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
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

    // Introspect verifier - calls exchange service
    static class IntrospectApiKeyVerifier implements ApiKeyVerifier {
        private static final Pattern JWT_EXP_PATTERN = Pattern.compile("\"exp\"\\s*:\\s*(\\d+)");

        private final RestClient restClient;
        private final long positiveTtlSeconds;
        private final Cache<String, CachedPrincipal> positiveCache;
        private final Cache<String, Boolean> negativeCache;

        IntrospectApiKeyVerifier(SecurityStarterProperties props, RestClient.Builder builder) {
            var factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout((int) Duration.ofSeconds(1).toMillis());
            factory.setReadTimeout((int) Duration.ofSeconds(2).toMillis());

            this.restClient = builder.clone()
                    .baseUrl(props.apiKey().exchangeUrl())
                    .requestFactory(factory)
                    .build();

            this.positiveTtlSeconds = props.apiKey().cacheTtl() != null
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
            if (apiKey == null || apiKey.isBlank()) {
                return Optional.empty();
            }
            String trimmedKey = apiKey.trim();
            String cacheKey = cacheKey("k:", trimmedKey);

            Optional<PlayerPrincipal> cached = getValidCached(cacheKey);
            if (cached != null) {
                return cached;
            }
            if (Boolean.TRUE.equals(negativeCache.getIfPresent(cacheKey))) {
                return Optional.empty();
            }
            try {
                var response = restClient.get()
                        .uri("/api/me")
                        .header("X-API-Key", trimmedKey)
                        .retrieve()
                        .toEntity(PlayerPrincipal.class);

                if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                    Instant expiresAt = Instant.now().plusSeconds(positiveTtlSeconds);
                    positiveCache.put(cacheKey, new CachedPrincipal(response.getBody(), expiresAt));
                    return Optional.of(response.getBody());
                }
                return Optional.empty();
            } catch (HttpClientErrorException ex) {
                HttpStatusCode status = ex.getStatusCode();
                if (status.value() == 401 || status.value() == 403) {
                    negativeCache.put(cacheKey, Boolean.TRUE);
                    return Optional.empty();
                }
                throw new AuthBackendUnavailableException("Exchange introspection client error: " + status.value(), ex);
            } catch (Exception e) {
                throw new AuthBackendUnavailableException("Exchange introspection unavailable", e);
            }
        }

        @Override
        public Optional<PlayerPrincipal> verifyBearerToken(String bearerToken) {
            if (bearerToken == null || bearerToken.isBlank()) {
                return Optional.empty();
            }
            String trimmedToken = bearerToken.trim();
            String cacheKey = cacheKey("b:", trimmedToken);

            Optional<PlayerPrincipal> cached = getValidCached(cacheKey);
            if (cached != null) {
                return cached;
            }
            if (Boolean.TRUE.equals(negativeCache.getIfPresent(cacheKey))) {
                return Optional.empty();
            }
            try {
                var response = restClient.get()
                        .uri("/api/me")
                        .header("Authorization", "Bearer " + trimmedToken)
                        .retrieve()
                        .toEntity(PlayerPrincipal.class);

                if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                    Instant now = Instant.now();
                    Instant defaultExpiry = now.plusSeconds(positiveTtlSeconds);
                    Instant expiresAt = extractJwtExpiration(trimmedToken)
                            .filter(jwtExp -> jwtExp.isBefore(defaultExpiry))
                            .orElse(defaultExpiry);
                    if (expiresAt.isAfter(now)) {
                        positiveCache.put(cacheKey, new CachedPrincipal(response.getBody(), expiresAt));
                    }
                    return Optional.of(response.getBody());
                }
                return Optional.empty();
            } catch (HttpClientErrorException ex) {
                HttpStatusCode status = ex.getStatusCode();
                if (status.value() == 401 || status.value() == 403) {
                    negativeCache.put(cacheKey, Boolean.TRUE);
                    return Optional.empty();
                }
                throw new AuthBackendUnavailableException("Exchange bearer introspection error: " + status.value(), ex);
            } catch (Exception e) {
                throw new AuthBackendUnavailableException("Exchange bearer introspection unavailable", e);
            }
        }

        private Optional<PlayerPrincipal> getValidCached(String cacheKey) {
            CachedPrincipal entry = positiveCache.getIfPresent(cacheKey);
            if (entry == null) {
                return null;
            }
            if (!entry.expiresAt().isAfter(Instant.now())) {
                positiveCache.invalidate(cacheKey);
                return null;
            }
            return Optional.of(entry.principal());
        }

        private static String cacheKey(String prefix, String rawSecret) {
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256")
                        .digest((prefix + rawSecret).getBytes(StandardCharsets.UTF_8));
                return prefix + HexFormat.of().formatHex(digest);
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-256 not available", e);
            }
        }

        private static Optional<Instant> extractJwtExpiration(String token) {
            String[] parts = token.split("\\.");
            if (parts.length != 3) {
                return Optional.empty();
            }
            try {
                byte[] decoded = Base64.getUrlDecoder().decode(parts[1]);
                String payload = new String(decoded, StandardCharsets.UTF_8);
                Matcher matcher = JWT_EXP_PATTERN.matcher(payload);
                if (matcher.find()) {
                    long expEpochSeconds = Long.parseLong(matcher.group(1));
                    return Optional.of(Instant.ofEpochSecond(expEpochSeconds));
                }
            } catch (IllegalArgumentException ignored) {
                // Opaque or malformed token - fall back to configured TTL
            }
            return Optional.empty();
        }

        private record CachedPrincipal(PlayerPrincipal principal, Instant expiresAt) {}
    }

    // Disabled verifier - for tests
    static class DisabledApiKeyVerifier implements ApiKeyVerifier {
        @Override
        public Optional<PlayerPrincipal> verify(String apiKey) {
            return Optional.empty();
        }
    }
}
