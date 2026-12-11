package io.lolance.exchange.domain.model;

import java.time.Instant;
import java.util.UUID;

public record IdempotencyKey(
        UUID playerId,
        String key,
        String requestHash,
        UUID orderId,
        Instant createdAt
) {
}
