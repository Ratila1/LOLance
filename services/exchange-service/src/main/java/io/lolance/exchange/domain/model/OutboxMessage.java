package io.lolance.exchange.domain.model;

import java.time.Instant;
import java.util.UUID;

public record OutboxMessage(
        UUID id,
        String topic,
        String key,
        String eventType,
        String payloadJson,
        String traceContext,
        Instant createdAt,
        Instant publishedAt,
        int attempts,
        Instant availableAt,
        Instant deadAt,
        String lastError,
        int dltAttempts,
        Instant dltPublishedAt
) {
    public static OutboxMessage pending(UUID id, String topic, String key, String eventType,
                                        String payloadJson, String traceContext, Instant createdAt) {
        return new OutboxMessage(id, topic, key, eventType, payloadJson, traceContext, createdAt,
                null, 0, createdAt, null, null, 0, null);
    }
}
