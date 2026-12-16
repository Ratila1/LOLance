package io.lolance.exchange.infrastructure.persistence;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

@Component
public class IdempotencyKeyCleanupScheduler {
    private static final int BATCH_SIZE = 1000;
    private static final Duration TTL = Duration.ofHours(24);

    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final Counter expiredTotal;

    public IdempotencyKeyCleanupScheduler(IdempotencyKeyRepository idempotencyKeyRepository, MeterRegistry meterRegistry) {
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.expiredTotal = Counter.builder("exchange_idempotency_keys_expired_total")
                .description("Number of idempotency keys removed by the TTL cleanup")
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${exchange.idempotency.cleanup.interval-ms:3600000}")
    public void cleanupIdempotencyKeys() {
        Instant cutoff = Instant.now().minus(TTL);
        int deleted;
        do {
            deleted = idempotencyKeyRepository.deleteExpired(cutoff, BATCH_SIZE);
            if (deleted > 0) {
                expiredTotal.increment(deleted);
            }
        } while (deleted == BATCH_SIZE);
    }
}
