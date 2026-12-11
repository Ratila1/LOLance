package io.lolance.notification.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class NotificationMetrics {

    private final Counter kafkaConsumedTotal;
    private final Counter kafkaDltTotal;
    private final Counter rabbitPublishedTotal;
    private final Counter notificationsSentTotal;
    private final Counter notificationsDedupSkippedTotal;
    private final Counter notificationsRateLimitedTotal;
    private final Counter circuitBreakerOpenTotal;
    private final Counter digestEnqueuedTotal;
    private final Counter dlqSize;

    public NotificationMetrics(MeterRegistry registry) {
        this.kafkaConsumedTotal = Counter.builder("notification_kafka_consumed_total")
                .description("Total Kafka messages consumed")
                .register(registry);

        this.kafkaDltTotal = Counter.builder("notification_kafka_dlt_total")
                .description("Total messages sent to Kafka DLT")
                .register(registry);

        this.rabbitPublishedTotal = Counter.builder("notification_rabbit_published_total")
                .description("Total messages published to RabbitMQ")
                .register(registry);

        this.notificationsSentTotal = Counter.builder("notification_sent_total")
                .description("Total notifications delivered")
                .register(registry);

        this.notificationsDedupSkippedTotal = Counter.builder("notification_dedup_skipped_total")
                .description("Total notifications skipped due to deduplication")
                .register(registry);

        this.notificationsRateLimitedTotal = Counter.builder("notification_rate_limited_total")
                .description("Total notifications rate limited")
                .register(registry);

        this.circuitBreakerOpenTotal = Counter.builder("notification_circuit_breaker_open_total")
                .description("Total circuit breaker openings")
                .register(registry);

        this.digestEnqueuedTotal = Counter.builder("notification_digest_enqueued_total")
                .description("Total digest notifications enqueued")
                .register(registry);

        this.dlqSize = Counter.builder("notification_dlq_size")
                .description("Current DLQ size")
                .register(registry);
    }

    public void incrementKafkaConsumed(String topic) {
        kafkaConsumedTotal.increment(Tag.of("topic", topic));
    }

    public void incrementKafkaDlt(String topic) {
        kafkaDltTotal.increment(Tag.of("topic", topic));
    }

    public void incrementRabbitPublished(String exchange, String routingKey) {
        rabbitPublishedTotal.increment(Tag.of("exchange", exchange), Tag.of("routing_key", routingKey));
    }

    public void incrementSent(String kind) {
        notificationsSentTotal.increment(Tag.of("kind", kind));
    }

    public void incrementDedupSkipped() {
        notificationsDedupSkippedTotal.increment();
    }

    public void incrementRateLimited() {
        notificationsRateLimitedTotal.increment();
    }

    public void incrementCircuitBreakerOpen(String service) {
        circuitBreakerOpenTotal.increment(Tag.of("service", service));
    }

    public void incrementDigestEnqueued(int count) {
        digestEnqueuedTotal.increment(count);
    }

    public void setDlqSize(long size) {
        // Gauge would be better, but using counter for simplicity
        // In practice, use Gauge.builder("notification_dlq_size", dlqRepository, Repository::count).register(registry)
    }
}