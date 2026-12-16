package io.lolance.notification.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class NotificationMetrics {

    private final MeterRegistry registry;
    private final Counter notificationsDedupSkippedTotal;
    private final Counter notificationsRateLimitedTotal;
    private final Counter digestEnqueuedTotal;

    public NotificationMetrics(MeterRegistry registry) {
        this.registry = registry;

        this.notificationsDedupSkippedTotal = Counter.builder("notification_dedup_skipped_total")
                .description("Total notifications skipped due to deduplication")
                .register(registry);

        this.notificationsRateLimitedTotal = Counter.builder("notification_rate_limited_total")
                .description("Total notifications rate limited")
                .register(registry);

        this.digestEnqueuedTotal = Counter.builder("notification_digest_enqueued_total")
                .description("Total digest notifications enqueued")
                .register(registry);
    }

    public void incrementKafkaConsumed(String topic) {
        registry.counter("notification_kafka_consumed_total", "topic", topic).increment();
    }

    public void incrementKafkaDlt(String topic) {
        registry.counter("notification_kafka_dlt_total", "topic", topic).increment();
    }

    public void incrementRabbitPublished(String exchange, String routingKey) {
        registry.counter("notification_rabbit_published_total",
                "exchange", exchange, "routing_key", routingKey).increment();
    }

    public void incrementSent(String kind) {
        registry.counter("notification_sent_total", "kind", kind).increment();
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
}
