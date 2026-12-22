package com.lolance.memeservice.integration.hypenews;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;

@Slf4j
@Component
public class HypeNewsClient {

    private final RestClient restClient;
    private final HypeNewsProperties properties;
    private final CircuitBreaker circuitBreaker;
    private final Retry retry;

    public HypeNewsClient(
        ObjectProvider<RestClient.Builder> restClientBuilderProvider,
        HypeNewsProperties properties,
        ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        this.properties = properties;

        HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()))
            .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(properties.getReadTimeoutMs()));

        RestClient.Builder builder = restClientBuilderProvider.getIfAvailable(RestClient::builder);
        this.restClient = builder
            .baseUrl(properties.getBaseUrl())
            .requestFactory(requestFactory)
            .build();

        CircuitBreakerConfig cbConfig = CircuitBreakerConfig.custom()
            .failureRateThreshold(50.0f)
            .slowCallRateThreshold(50.0f)
            .slowCallDurationThreshold(Duration.ofSeconds(2))
            .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
            .slidingWindowSize(10)
            .minimumNumberOfCalls(5)
            .waitDurationInOpenState(Duration.ofSeconds(20))
            .permittedNumberOfCallsInHalfOpenState(3)
            .build();
        CircuitBreakerRegistry circuitBreakerRegistry = CircuitBreakerRegistry.of(cbConfig);
        this.circuitBreaker = circuitBreakerRegistry.circuitBreaker("hype-news");

        MeterRegistry meterRegistry = meterRegistryProvider.getIfAvailable();
        if (meterRegistry != null) {
            TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(circuitBreakerRegistry).bindTo(meterRegistry);
        }

        RetryConfig retryConfig = RetryConfig.custom()
            .maxAttempts(3)
            .intervalFunction(IntervalFunction.ofExponentialRandomBackoff(Duration.ofMillis(300), 2.0, 0.5))
            .ignoreExceptions(CallNotPermittedException.class, HttpClientErrorException.class)
            .build();
        this.retry = Retry.of("hype-news", retryConfig);
    }

    public Optional<HypeNewsPageResponse> fetchNews(String afterCursor, int limit) {
        Supplier<HypeNewsPageResponse> call = () -> restClient.get()
            .uri(uriBuilder -> {
                uriBuilder.path(properties.getNewsPath())
                    .queryParam("limit", limit);
                if (afterCursor != null && !afterCursor.isBlank()) {
                    uriBuilder.queryParam("after", afterCursor);
                }
                return uriBuilder.build();
            })
            .retrieve()
            .body(HypeNewsPageResponse.class);

        Supplier<HypeNewsPageResponse> resilientCall = Retry.decorateSupplier(
            retry,
            CircuitBreaker.decorateSupplier(circuitBreaker, call)
        );

        try {
            return Optional.ofNullable(resilientCall.get());
        } catch (CallNotPermittedException ex) {
            log.warn("HypeNews circuit breaker is OPEN; skipping news poll");
            return Optional.empty();
        } catch (Exception ex) {
            log.warn("Failed to poll HypeNews after retries: {}", ex.getMessage());
            return Optional.empty();
        }
    }
}
