package io.lolance.notification.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
public class NotificationMetrics {

    private final MeterRegistry registry;
    private final Counter notificationsDedupSkippedTotal;
    private final Counter notificationsRateLimitedTotal;
    private final Counter notificationsRetryTotal;
    private final Counter digestEnqueuedTotal;
    private final Counter marketPricePollsTotal;
    private final Counter marketPricePollErrorsTotal;
    private final Counter marketPriceCooldownSkippedTotal;

    public NotificationMetrics(MeterRegistry registry) {
        this.registry = registry;

        this.notificationsDedupSkippedTotal = Counter.builder("notification_dedup_skipped_total")
                .description("Total notifications skipped due to deduplication")
                .register(registry);

        this.notificationsRateLimitedTotal = Counter.builder("notification_rate_limited_total")
                .description("Total notifications rate limited")
                .register(registry);

        this.notificationsRetryTotal = Counter.builder("notification_retry_total")
                .description("Total notification retry attempts scheduled")
                .register(registry);

        this.digestEnqueuedTotal = Counter.builder("notification_digest_enqueued_total")
                .description("Total digest notifications enqueued")
                .register(registry);

        this.marketPricePollsTotal = Counter.builder("notification_market_price_polls_total")
                .description("Total completed market price quote polls")
                .register(registry);

        this.marketPricePollErrorsTotal = Counter.builder("notification_market_price_poll_errors_total")
                .description("Total errors during market price quote polling")
                .register(registry);

        this.marketPriceCooldownSkippedTotal = Counter.builder("notification_market_price_cooldown_skipped_total")
                .description("Total market price alerts skipped due to cooldown")
                .register(registry);
    }

    public void incrementKafkaConsumed(String topic) {
        registry.counter("notification_kafka_consumed_total", "topic", topic).increment();
    }

    public void incrementKafkaDlt(String topic) {
        registry.counter("kafka_dlt_messages_total",
                "service", "notification-service",
                "topic", topic).increment();
    }

    public void incrementRabbitPublished(String exchange, String routingKey) {
        registry.counter("notification_rabbit_published_total",
                "exchange", exchange, "routing_key", routingKey).increment();
    }

    public void incrementSent(String kind) {
        incrementSent(kind, "sent");
    }

    public void incrementSent(String kind, String result) {
        registry.counter("notification_sent_total", "kind", kind, "result", result).increment();
    }

    public void incrementRetry() {
        notificationsRetryTotal.increment();
    }

    public void recordTelegramLatency(Duration duration) {
        Timer.builder("notification_telegram_latency_seconds")
                .description("Telegram Bot API sendMessage latency")
                .publishPercentileHistogram()
                .register(registry)
                .record(duration);
    }

    public void incrementDedupSkipped() {
        notificationsDedupSkippedTotal.increment();
    }

    public void incrementRateLimited() {
        notificationsRateLimitedTotal.increment();
    }

    public void incrementCircuitBreakerOpen(String service) {
        registry.counter("notification_circuit_breaker_open_total", "service", service).increment();
    }

    public void incrementDigestEnqueued(int count) {
        digestEnqueuedTotal.increment(count);
    }

    public void incrementMarketPricePolls() {
        marketPricePollsTotal.increment();
    }

    public void incrementMarketPricePollErrors() {
        marketPricePollErrorsTotal.increment();
    }

    public void incrementMarketPriceCooldownSkipped() {
        marketPriceCooldownSkippedTotal.increment();
    }
}
