package io.lolance.notification.config;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("notification")
public record NotificationProperties(
        String sender,
        Kafka kafka,
        Telegram telegram,
        RateLimit rateLimit,
        Digest digest,
        Retry retry,
        Bus bus,
        String exchangeUrl,
        String marketDataUrl,
        String internalToken,
        MarketPrice marketPrice
) {
    public record Kafka(
            Topics topics
    ) {
        public record Topics(
                String trades,
                String news
        ) {}
    }

    public record Telegram(
            String baseUrl,
            String botToken,
            String botUsername,
            Polling polling,
            CircuitBreakerConfigProperties circuitBreaker
    ) {
        public record Polling(
                boolean enabled
        ) {}

        public record CircuitBreakerConfigProperties(
                int slidingWindowSize,
                int minimumNumberOfCalls,
                float failureRateThreshold,
                Duration waitDurationInOpenState,
                int permittedNumberOfCallsInHalfOpenState
        ) {}
    }

    public record RateLimit(
            boolean enabled,
            int perChatPerSecond,
            int globalPerSecond,
            Duration chatBucketTtl
    ) {}

    public record Digest(
            ZoneId zone,
            String enqueueCron,
            java.time.LocalTime deliveryTime,
            Duration portfolioConnectTimeout,
            Duration portfolioReadTimeout
    ) {}

    public record Retry(
            List<Integer> intervalsMs
    ) {}

    public record Bus(
            String exchange,
            String sendQueue,
            String retryExchange,
            String dlq,
            String digestDelay
    ) {}

    public record MarketPrice(
            boolean enabled,
            Duration pollInterval,
            Duration cooldown,
            Duration connectTimeout,
            Duration readTimeout
    ) {}
}