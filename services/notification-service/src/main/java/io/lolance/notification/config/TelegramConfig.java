package io.lolance.notification.config;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.lolance.notification.dispatch.TelegramApiClient;
import io.lolance.notification.dispatch.TelegramApiClientImpl;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Configuration
public class TelegramConfig {

    /**
     * Created for both senders: the polling listener needs it even when notifications are logged
     * instead of delivered, and TelegramSender requires it as a constructor dependency.
     */
    @Bean
    public TelegramApiClient telegramApiClient(NotificationProperties props, RestClient.Builder restClientBuilder) {
        return new TelegramApiClientImpl(
                restClientBuilder,
                props.telegram().baseUrl(),
                props.telegram().botToken(),
                Duration.ofSeconds(2),
                Duration.ofSeconds(5),
                Duration.ofSeconds(35)
        );
    }

    @Bean
    public CircuitBreakerRegistry telegramCircuitBreakerRegistry(NotificationProperties props, MeterRegistry meterRegistry) {
        var cbProps = props.telegram() != null ? props.telegram().circuitBreaker() : null;
        int slidingWindow = cbProps != null && cbProps.slidingWindowSize() > 0 ? cbProps.slidingWindowSize() : 10;
        int minCalls = cbProps != null && cbProps.minimumNumberOfCalls() > 0 ? cbProps.minimumNumberOfCalls() : 5;
        float failureRate = cbProps != null && cbProps.failureRateThreshold() > 0 ? cbProps.failureRateThreshold() : 50f;
        Duration waitOpen = cbProps != null && cbProps.waitDurationInOpenState() != null
                ? cbProps.waitDurationInOpenState() : Duration.ofSeconds(30);
        int halfOpenCalls = cbProps != null && cbProps.permittedNumberOfCallsInHalfOpenState() > 0
                ? cbProps.permittedNumberOfCallsInHalfOpenState() : 3;

        var config = CircuitBreakerConfig.custom()
                .slidingWindowSize(slidingWindow)
                .minimumNumberOfCalls(minCalls)
                .failureRateThreshold(failureRate)
                .waitDurationInOpenState(waitOpen)
                .permittedNumberOfCallsInHalfOpenState(halfOpenCalls)
                .build();

        var registry = CircuitBreakerRegistry.of(config);
        TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(registry).bindTo(meterRegistry);
        return registry;
    }

    @Bean
    public CircuitBreaker telegramCircuitBreaker(CircuitBreakerRegistry registry) {
        return registry.circuitBreaker("telegram");
    }
}
