package io.lolance.exchange.infrastructure.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;

@ConfigurationProperties(prefix = "exchange.outbox.publisher")
@Validated
public record OutboxPublisherProperties(
        @Min(1) @Max(1000) int batchSize,
        @Positive int leaseSeconds,
        @Min(1) @Max(20) int maxAttempts,
        @Positive int sendTimeoutSeconds,
        @Positive int pollIntervalMs,
        boolean enabled
) {
    public static final int DEFAULT_BATCH_SIZE = 100;
    public static final int DEFAULT_LEASE_SECONDS = 30;
    public static final int DEFAULT_MAX_ATTEMPTS = 5;
    public static final int DEFAULT_SEND_TIMEOUT_SECONDS = 10;
    public static final int DEFAULT_POLL_INTERVAL_MS = 1000;
    public static final boolean DEFAULT_ENABLED = true;

    public OutboxPublisherProperties() {
        this(DEFAULT_BATCH_SIZE, DEFAULT_LEASE_SECONDS, DEFAULT_MAX_ATTEMPTS,
                DEFAULT_SEND_TIMEOUT_SECONDS, DEFAULT_POLL_INTERVAL_MS, DEFAULT_ENABLED);
    }
}