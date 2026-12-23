package io.lolance.notification.domain;

import java.time.Instant;
import java.util.UUID;

public record Subscription(
        UUID id,
        UUID playerId,
        SubscriptionType type,
        String ticker,
        Long thresholdMinor,
        boolean oneShot,
        boolean active,
        Instant lastTriggeredAt
) {
    public Subscription(UUID id, UUID playerId, SubscriptionType type, String ticker,
                        Long thresholdMinor, boolean oneShot, boolean active) {
        this(id, playerId, type, ticker, thresholdMinor, oneShot, active, null);
    }
}