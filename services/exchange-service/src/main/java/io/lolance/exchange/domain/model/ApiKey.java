package io.lolance.exchange.domain.model;

import java.time.Instant;
import java.util.UUID;

public record ApiKey(
        String keyHash,
        String keyPrefix,
        UUID playerId,
        String name,
        Instant createdAt,
        Instant lastUsedAt,
        Instant expiresAt,
        boolean revoked
) {
}
