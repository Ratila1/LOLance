package io.lolance.notification.domain;

import java.util.UUID;

public record Subscription(
        UUID id,
        UUID playerId,
        SubscriptionType type,
        String ticker,
        Long thresholdMinor,
        boolean oneShot,
        boolean active
) {}