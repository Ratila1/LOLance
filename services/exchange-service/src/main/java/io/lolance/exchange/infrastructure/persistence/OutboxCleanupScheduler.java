package io.lolance.exchange.infrastructure.persistence;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Debezium streams outbox inserts to Kafka but never updates {@code published_at}.
 * Without a retention policy the outbox table grows forever, so delete rows after
 * a short grace period (the WAL/slot still carries the change if Debezium is down).
 */
@Component
public class OutboxCleanupScheduler {
    private final OutboxRepository outboxRepository;
    private final Counter cleanedUpTotal;
    private final Duration retention;
    private final int batchSize;

    public OutboxCleanupScheduler(
            OutboxRepository outboxRepository,
            MeterRegistry meterRegistry,
            @Value("${exchange.outbox.retention-hours:1}") long retentionHours,
            @Value("${exchange.outbox.cleanup.batch-size:1000}") int batchSize) {
        if (retentionHours <= 0) {
            throw new IllegalArgumentException("exchange.outbox.retention-hours must be positive");
        }
        if (batchSize <= 0) {
            throw new IllegalArgumentException("exchange.outbox.cleanup.batch-size must be positive");
        }
        this.outboxRepository = outboxRepository;
        this.retention = Duration.ofHours(retentionHours);
        this.batchSize = batchSize;
        this.cleanedUpTotal = Counter.builder("exchange_outbox_cleaned_up_total")
                .description("Number of outbox rows removed by the retention cleanup")
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${exchange.outbox.cleanup.interval-ms:300000}")
    public void cleanupOutbox() {
        Instant cutoff = Instant.now().minus(retention);
        int deleted;
        do {
            deleted = outboxRepository.deleteOlderThan(cutoff, batchSize);
            if (deleted > 0) {
                cleanedUpTotal.increment(deleted);
            }
        } while (deleted == batchSize);
    }
}
