package io.lolance.notification.observability;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationMetricsTest {

    @Test
    void metricsCountersIncrement() {
        var registry = new SimpleMeterRegistry();
        var metrics = new NotificationMetrics(registry);

        metrics.incrementKafkaConsumed("trades");
        metrics.incrementKafkaConsumed("news");
        
        assertThat(registry.counter("notification_kafka_consumed_total", "topic", "trades").count()).isEqualTo(1.0);
        assertThat(registry.counter("notification_kafka_consumed_total", "topic", "news").count()).isEqualTo(1.0);
    }

    @Test
    void dedupSkippedIncrements() {
        var registry = new SimpleMeterRegistry();
        var metrics = new NotificationMetrics(registry);

        metrics.incrementDedupSkipped();
        metrics.incrementDedupSkipped();
        
        assertThat(registry.counter("notification_dedup_skipped_total").count()).isEqualTo(2.0);
    }

    @Test
    void rateLimitedIncrements() {
        var registry = new SimpleMeterRegistry();
        var metrics = new NotificationMetrics(registry);

        metrics.incrementRateLimited();
        
        assertThat(registry.counter("notification_rate_limited_total").count()).isEqualTo(1.0);
    }

    @Test
    void circuitBreakerOpenIncrements() {
        var registry = new SimpleMeterRegistry();
        var metrics = new NotificationMetrics(registry);

        metrics.incrementCircuitBreakerOpen("telegram");
        
        assertThat(registry.counter("notification_circuit_breaker_open_total", "service", "telegram").count()).isEqualTo(1.0);
    }

    @Test
    void digestEnqueuedIncrements() {
        var registry = new SimpleMeterRegistry();
        var metrics = new NotificationMetrics(registry);

        metrics.incrementDigestEnqueued(5);
        
        assertThat(registry.counter("notification_digest_enqueued_total").count()).isEqualTo(5.0);
    }

    @Test
    void marketPriceMetricsIncrement() {
        var registry = new SimpleMeterRegistry();
        var metrics = new NotificationMetrics(registry);

        metrics.incrementMarketPricePolls();
        metrics.incrementMarketPricePollErrors();
        metrics.incrementMarketPriceCooldownSkipped();

        assertThat(registry.counter("notification_market_price_polls_total").count()).isEqualTo(1.0);
        assertThat(registry.counter("notification_market_price_poll_errors_total").count()).isEqualTo(1.0);
        assertThat(registry.counter("notification_market_price_cooldown_skipped_total").count()).isEqualTo(1.0);
    }
}